package wardenchests;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/**
 * Merged automation from warden-auto:
 *  - Auto-respawn on death
 *  - Auto-TP home on full inventory or low/expired invisibility (waits for pvpSeconds == 0)
 *  - Auto-eat & auto-potion from hotbar
 *  - Base chest logistics (storage & supply) using PathFinder + HumanWalker (waits for pvpSeconds == 0)
 */
final class AutoActions {
    enum Phase {
        IDLE,
        WAITING_PVP_HOME,
        WAITING_HOME_ARRIVAL,
        WAITING_PVP_STORAGE,
        WALKING_STORAGE,
        TRANSFER_STORAGE,
        WAITING_PVP_SUPPLY,
        WALKING_SUPPLY,
        TRANSFER_SUPPLY,
        WAITING_PVP_RETURN
    }

    private static Phase phase = Phase.IDLE;
    private static int chestIdx;
    private static BlockPos currentTarget;
    private static int waitTicks;
    private static int arrivedTicks;
    private static int transferDelayTicks;
    private static int storeClicks;
    private static int respawnDelayTicks = -1;
    private static long lastHomeTpMs;
    private static Vec3d homeTpStartPos;
    private static net.minecraft.world.World homeTpStartWorld;
    private static boolean autoTriggered;
    private static String homeReason = "";

    // Hotbar consumable state
    private enum ConsumeState { IDLE, EATING, DRINKING }
    private static ConsumeState consumeState = ConsumeState.IDLE;
    private static int prevSlot = -1;
    private static int consumeCooldown;
    private static int useTicks;

    private AutoActions() {
    }

    static Phase getPhase() {
        return phase;
    }

    static boolean isBusy() {
        return phase != Phase.IDLE;
    }

    static BlockPos walkingTarget() {
        return isWalkingBase() ? currentTarget : null;
    }

    static boolean isWalkingBase() {
        return phase == Phase.WALKING_STORAGE || phase == Phase.WALKING_SUPPLY;
    }

    static String statusText() {
        return switch (phase) {
            case IDLE -> "Ожидание";
            case WAITING_PVP_HOME -> "Жду PvP → домой (" + homeReason + ")";
            case WAITING_HOME_ARRIVAL -> "Жду ТП домой…";
            case WAITING_PVP_STORAGE -> "Жду PvP → склад";
            case WALKING_STORAGE -> "Иду к складу";
            case TRANSFER_STORAGE -> "Выгрузка в склад";
            case WAITING_PVP_SUPPLY -> "Жду PvP → припасы";
            case WALKING_SUPPLY -> "Иду к припасам";
            case TRANSFER_SUPPLY -> "Забор припасов";
            case WAITING_PVP_RETURN -> "Жду PvP → варден";
        };
    }

    static void startStorageCycle(MinecraftClient client, boolean manual) {
        if (allStoragePositions(client).isEmpty()) {
            say(client, "Сундуки склада не добавлены");
            return;
        }
        chestIdx = 0;
        autoTriggered = !manual;
        phase = Phase.WAITING_PVP_STORAGE;
        waitTicks = 0;
    }

    static void startSupplyCycle(MinecraftClient client, boolean manual) {
        if (allSupplyPositions(client).isEmpty()) {
            say(client, "Сундуки припасов не добавлены");
            return;
        }
        chestIdx = 0;
        autoTriggered = !manual;
        phase = Phase.WAITING_PVP_SUPPLY;
        waitTicks = 0;
    }

    /**
     * Walking has just been switched on: go home first when away from the city, or when something
     * is needed, then unload, restock and return to the warden.
     */
    static void onWalkEnabled(MinecraftClient client) {
        ChestConfig cfg = ChestConfig.get();
        if (client == null || client.player == null || client.world == null || phase != Phase.IDLE
                || !cfg.autoBaseLogistics) {
            return;
        }
        boolean storage = !allStoragePositions(client).isEmpty();
        boolean supply = !allSupplyPositions(client).isEmpty();
        if (!storage && !supply) {
            warn(client, "Не добавлены сундуки склада и припасов: J → База → «+ Сундук…», глядя на сундук");
            return;
        }
        if (cfg.potionKey.isEmpty()) {
            warn(client, "Зелье не задано: J → База → «Зелье из руки»");
        }
        String potion = extractId(cfg.potionKey);
        String food = extractId(cfg.foodKey);
        boolean needed = countFreeMainSlots(client) <= cfg.freeSlots
                || supply && !potion.isEmpty() && countItemEverywhere(client, potion) == 0
                || supply && !food.isEmpty() && countItemEverywhere(client, food) == 0;
        boolean atBase = isNearBaseChests(client, 24.0);
        if (!atBase && ChestTracker.nearCity(client) && !needed) {
            return; // already in the city with everything: just walk the route
        }
        autoTriggered = true;
        chestIdx = 0;
        waitTicks = 0;
        homeReason = "старт цикла";
        phase = atBase ? Phase.WAITING_PVP_STORAGE : Phase.WAITING_PVP_HOME;
    }

    private static void warn(MinecraftClient client, String text) {
        client.player.sendMessage(Text.literal("§e[Warden] §f" + text), false);
    }

    static void cancel(MinecraftClient client) {
        phase = Phase.IDLE;
        currentTarget = null;
        waitTicks = 0;
        arrivedTicks = 0;
        homeReason = "";
        homeTpStartPos = null;
        homeTpStartWorld = null;
        HumanWalker.stop(client);
    }

    static void tick(MinecraftClient client) {
        if (client == null || client.player == null || client.interactionManager == null) {
            return;
        }
        ChestConfig cfg = ChestConfig.get();
        ClientPlayerEntity player = client.player;

        // 1. Auto-respawn on death with natural human delay
        if (cfg.autoRespawn && (client.currentScreen instanceof DeathScreen || !player.isAlive())) {
            if (respawnDelayTicks < 0) {
                respawnDelayTicks = 12 + ThreadLocalRandom.current().nextInt(14);
            } else if (--respawnDelayTicks <= 0) {
                player.requestRespawn();
                respawnDelayTicks = -1;
                cancel(client);
                say(client, "Авто-возрождение");
            }
            return;
        }
        respawnDelayTicks = -1;

        // 2. Auto-eat & auto-potion
        tickConsumables(client, cfg, player);

        // 3. Auto triggers when idle
        if (phase == Phase.IDLE) {
            long now = System.currentTimeMillis();
            boolean inCity = ChestTracker.nearCity(client);
            int freeMain = countFreeMainSlots(client);

            // Auto-TP home from city on full inventory or low/expired invisibility
            if (inCity && now - lastHomeTpMs > 20_000L) {
                if (cfg.autoHomeOnInvisLow && !cfg.potionKey.isEmpty()) {
                    StatusEffectInstance invis = player.getStatusEffect(StatusEffects.INVISIBILITY);
                    if (invis != null && !invis.isInfinite() && invis.getDuration() <= cfg.invisWarnSeconds * 20) {
                        homeReason = "невид. " + (invis.getDuration() / 20) + "с";
                        phase = Phase.WAITING_PVP_HOME;
                        autoTriggered = true;
                        return;
                    }
                    if (invis == null && Base.wasInvisible()) {
                        homeReason = "невид. кончилась";
                        phase = Phase.WAITING_PVP_HOME;
                        autoTriggered = true;
                        return;
                    }
                }
                if (cfg.autoHomeOnFull && freeMain <= cfg.freeSlots) {
                    homeReason = "инв. полон (" + freeMain + ")";
                    phase = Phase.WAITING_PVP_HOME;
                    autoTriggered = true;
                    return;
                }
            }

            // Auto base logistics when near base (NOT in city) and PvP is clear
            if (cfg.autoBaseLogistics && !inCity && !Travel.isInPvp() && client.currentScreen == null
                    && isNearBaseChests(client, 24.0)) {
                if (freeMain <= cfg.freeSlots && !allStoragePositions(client).isEmpty()) {
                    startStorageCycle(client, false);
                    return;
                }
            }
            return;
        }

        // 4. Active state machine (ALL teleports & base chest work wait for pvpSeconds == 0!)
        switch (phase) {
            case WAITING_PVP_HOME -> {
                if (Travel.isInPvp() || Travel.isTpWaiting()) {
                    Travel.notifyWaiting(client, "авто-ТП домой (" + homeReason + ")");
                    return;
                }
                homeTpStartPos = player.getEntityPos();
                homeTpStartWorld = client.world;
                if (Travel.sendWithAnarchy(client, cfg.homeAnarchy, cfg.homeCommand, false)) {
                    lastHomeTpMs = System.currentTimeMillis();
                    say(client, "Авто-ТП домой: " + homeReason);
                    if (cfg.autoBaseLogistics && (!allStoragePositions(client).isEmpty()
                            || !allSupplyPositions(client).isEmpty())) {
                        waitTicks = 0;
                        phase = Phase.WAITING_HOME_ARRIVAL;
                    } else {
                        cancel(client);
                    }
                } else {
                    cancel(client);
                }
            }
            case WAITING_HOME_ARRIVAL -> {
                if (Travel.isInPvp()) {
                    // Combat interrupted teleport warmup — go back to waiting for PvP clear
                    phase = Phase.WAITING_PVP_HOME;
                    waitTicks = 0;
                    return;
                }
                boolean nearBase = isNearBaseChests(client, 24.0);
                boolean worldChanged = homeTpStartWorld != null && client.world != homeTpStartWorld;
                boolean jumped = homeTpStartPos != null && player.getEntityPos().distanceTo(homeTpStartPos) > 15.0;
                boolean arrived = nearBase || ((worldChanged || jumped) && !ChestTracker.nearCity(client));
                if (arrived) {
                    chestIdx = 0;
                    waitTicks = 0;
                    phase = Phase.WAITING_PVP_STORAGE;
                    return;
                }
                waitTicks++;
                // Allow up to 12 seconds for 0..7s server TP delay + chunk loading
                if (waitTicks > 240) {
                    say(client, "Не подтверждено прибытие домой — отмена цикла");
                    cancel(client);
                }
            }
            case WAITING_PVP_STORAGE -> {
                if (Travel.isInPvp()) {
                    Travel.notifyWaiting(client, "выгрузка в склад");
                    return;
                }
                List<BlockPos> list = allStoragePositions(client);
                if (chestIdx >= list.size() || !hasSomethingToStore(client)) {
                    finishStorageThenSupply(client, cfg);
                    return;
                }
                currentTarget = list.get(chestIdx);
                phase = Phase.WALKING_STORAGE;
                waitTicks = 0;
                arrivedTicks = 0;
            }
            case WALKING_STORAGE -> {
                if (Travel.isInPvp()) {
                    phase = Phase.WAITING_PVP_STORAGE;
                    HumanWalker.stop(client);
                    return;
                }
                PathFinder.tick(client, currentTarget, 0, List.of());
                if (walkAndOpen(client, currentTarget)) {
                    phase = Phase.TRANSFER_STORAGE;
                    transferDelayTicks = 10;
                    storeClicks = 0;
                }
            }
            case TRANSFER_STORAGE -> {
                if (tickTransfer(client, true)) {
                    chestIdx++;
                    if (!hasSomethingToStore(client)) {
                        finishStorageThenSupply(client, cfg);
                    } else if (chestIdx >= allStoragePositions(client).size()) {
                        // Every chest has been tried and items are left: do not go back with them.
                        warn(client, "Все сундуки склада полные — освободи место или добавь ещё. Цикл остановлен");
                        cancel(client);
                        HumanWalker.setEnabled(client, false);
                    } else {
                        phase = Phase.WAITING_PVP_STORAGE;
                    }
                }
            }
            case WAITING_PVP_SUPPLY -> {
                if (Travel.isInPvp()) {
                    Travel.notifyWaiting(client, "забор припасов");
                    return;
                }
                List<BlockPos> list = allSupplyPositions(client);
                if (chestIdx >= list.size()) {
                    finishLogistics(client, cfg);
                    return;
                }
                currentTarget = list.get(chestIdx);
                phase = Phase.WALKING_SUPPLY;
                waitTicks = 0;
                arrivedTicks = 0;
            }
            case WALKING_SUPPLY -> {
                if (Travel.isInPvp()) {
                    phase = Phase.WAITING_PVP_SUPPLY;
                    HumanWalker.stop(client);
                    return;
                }
                PathFinder.tick(client, currentTarget, 0, List.of());
                if (walkAndOpen(client, currentTarget)) {
                    phase = Phase.TRANSFER_SUPPLY;
                    transferDelayTicks = 10;
                }
            }
            case TRANSFER_SUPPLY -> {
                if (tickTransfer(client, false)) {
                    chestIdx++;
                    boolean foodOk = extractId(cfg.foodKey).isEmpty()
                            || countItemEverywhere(client, extractId(cfg.foodKey)) >= cfg.foodCount;
                    boolean potOk = extractId(cfg.potionKey).isEmpty()
                            || countItemEverywhere(client, extractId(cfg.potionKey)) >= cfg.potionCount;
                    if ((foodOk && potOk) || chestIdx >= allSupplyPositions(client).size()) {
                        finishLogistics(client, cfg);
                    } else {
                        phase = Phase.WAITING_PVP_SUPPLY;
                    }
                }
            }
            case WAITING_PVP_RETURN -> {
                if (Travel.isInPvp() || Travel.isTpWaiting()) {
                    Travel.notifyWaiting(client, "возврат на вардена");
                    return;
                }
                Travel.sendWithAnarchy(client, cfg.wardenAnarchy, cfg.wardenCommand, false);
                cancel(client);
            }
            default -> cancel(client);
        }
    }

    /** Whether the chest part of the window can still take some of this stack. */
    private static boolean fits(GenericContainerScreenHandler handler, int chestSize, ItemStack stack) {
        for (int i = 0; i < chestSize; i++) {
            ItemStack there = handler.getSlot(i).getStack();
            if (there.isEmpty() || ItemStack.areItemsAndComponentsEqual(there, stack)
                    && there.getCount() < there.getMaxCount()) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSomethingToStore(MinecraftClient client) {
        for (int i = 9; i < 36; i++) {
            ItemStack stack = client.player.getInventory().getStack(i);
            if (!stack.isEmpty() && !Base.isFood(stack) && !Base.isPotion(stack)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNearBaseChests(MinecraftClient client, double maxDist) {
        if (client.player == null) return false;
        double maxSq = maxDist * maxDist;
        for (BlockPos pos : allStoragePositions(client)) {
            if (client.player.squaredDistanceTo(Vec3d.ofCenter(pos)) <= maxSq) {
                return true;
            }
        }
        for (BlockPos pos : allSupplyPositions(client)) {
            if (client.player.squaredDistanceTo(Vec3d.ofCenter(pos)) <= maxSq) {
                return true;
            }
        }
        return false;
    }

    private static void finishStorageThenSupply(MinecraftClient client, ChestConfig cfg) {
        HumanWalker.stop(client);
        if (autoTriggered && !allSupplyPositions(client).isEmpty()) {
            chestIdx = 0;
            phase = Phase.WAITING_PVP_SUPPLY;
            waitTicks = 0;
        } else {
            finishLogistics(client, cfg);
        }
    }

    private static void finishLogistics(MinecraftClient client, ChestConfig cfg) {
        HumanWalker.stop(client);
        say(client, "Базовая логистика завершена");
        if (autoTriggered && cfg.autoReturnToWarden) {
            phase = Phase.WAITING_PVP_RETURN;
        } else {
            cancel(client);
        }
    }

    private static boolean walkAndOpen(MinecraftClient client, BlockPos target) {
        if (target == null) return true;
        ClientPlayerEntity player = client.player;
        if (player.currentScreenHandler instanceof GenericContainerScreenHandler) {
            HumanWalker.stop(client);
            return true;
        }
        boolean arrived = HumanWalker.walkToBaseChest(client, target);
        if (HumanWalker.consumeBaseGoalSkipped()) {
            say(client, "Застрял — пропускаю сундук " + formatPos(target));
            return true;
        }
        if (!arrived) {
            waitTicks++;
            if (waitTicks > 900) {
                say(client, "Не дошёл до сундука " + formatPos(target) + ", пропускаю");
                HumanWalker.stop(client);
                return true;
            }
            return false;
        }
        if (arrivedTicks >= 8 && (arrivedTicks - 8) % 18 == 0) { // let the camera settle first
            Vec3d eye = player.getEyePos();
            Vec3d center = Vec3d.ofCenter(target);
            Vec3d toChest = center.subtract(eye);
            double dot = toChest.lengthSquared() > 1.0e-4
                    ? toChest.normalize().dotProduct(player.getRotationVec(1.0F))
                    : 1.0;
            if (dot > 0.72) {
                net.minecraft.util.hit.BlockHitResult hit = client.world.raycast(new net.minecraft.world.RaycastContext(
                        eye, center,
                        net.minecraft.world.RaycastContext.ShapeType.OUTLINE,
                        net.minecraft.world.RaycastContext.FluidHandling.NONE, player));
                if (hit.getType() == net.minecraft.util.hit.HitResult.Type.BLOCK && PathFinder.sameChest(hit.getBlockPos(), target)) {
                    client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
                    player.swingHand(Hand.MAIN_HAND);
                }
            }
        }
        arrivedTicks++;
        if (arrivedTicks > 140) {
            say(client, "Пропускаю сундук " + formatPos(target));
            return true;
        }
        return false;
    }

    private static boolean tickTransfer(MinecraftClient client, boolean storage) {
        if (!(client.player.currentScreenHandler instanceof GenericContainerScreenHandler handler)) {
            return true;
        }
        if (transferDelayTicks > 0) {
            transferDelayTicks--;
            return false;
        }
        ChestConfig cfg = ChestConfig.get();
        int baseDelay = Math.max(2, Math.round(cfg.lootDelayMs / 50.0f));
        int delayTicks = Math.max(2, baseDelay + java.util.concurrent.ThreadLocalRandom.current().nextInt(-1, 3));
        int chestSize = handler.getRows() * 9;
        int totalSlots = handler.slots.size();

        if (!storage) {
            // Takes only as many as are missing, not whole stacks.
            if (Loot.restock(client, handler)) {
                transferDelayTicks = delayTicks;
                return false;
            }
            client.player.closeHandledScreen();
            return true;
        } else {
            int invStart = chestSize;
            int invEnd = totalSlots - 9;
            for (int i = invStart; i < invEnd; i++) {
                ItemStack stack = handler.getSlot(i).getStack();
                if (!stack.isEmpty() && !Base.isFood(stack) && !Base.isPotion(stack)
                        && storeClicks < 60 && fits(handler, chestSize, stack)) {
                    storeClicks++;
                    client.interactionManager.clickSlot(
                            handler.syncId, i, 0, SlotActionType.QUICK_MOVE, client.player);
                    transferDelayTicks = delayTicks;
                    return false;
                }
            }
            client.player.closeHandledScreen();
            return true;
        }
    }

    private static void tickConsumables(MinecraftClient client, ChestConfig cfg, ClientPlayerEntity player) {
        if (client.currentScreen != null) {
            if (consumeState != ConsumeState.IDLE) {
                client.options.useKey.setPressed(false);
                if (prevSlot != -1) {
                    player.getInventory().setSelectedSlot(prevSlot);
                    prevSlot = -1;
                }
                consumeState = ConsumeState.IDLE;
                consumeCooldown = 10;
            }
            return;
        }
        if (consumeCooldown > 0) {
            consumeCooldown--;
            return;
        }
        if (consumeState != ConsumeState.IDLE) {
            useTicks--;
            client.options.useKey.setPressed(true);
            if (useTicks <= 0 || (useTicks < 32 && !player.isUsingItem())) {
                client.options.useKey.setPressed(false);
                if (prevSlot != -1) {
                    player.getInventory().setSelectedSlot(prevSlot);
                    prevSlot = -1;
                }
                consumeState = ConsumeState.IDLE;
                consumeCooldown = 20;
            }
            return;
        }
        String potionId = extractId(cfg.potionKey);
        if (cfg.autoPotion && !potionId.isEmpty() && player.getHealth() <= cfg.lowHealth
                && !player.hasStatusEffect(StatusEffects.REGENERATION)) {
            int slot = findHotbarSlot(player, potionId);
            if (slot >= 0) {
                startUsing(client, player, slot, ConsumeState.DRINKING, 34);
                return;
            }
        }
        String foodId = extractId(cfg.foodKey);
        if (cfg.autoEat && !foodId.isEmpty() && player.getHungerManager().getFoodLevel() <= cfg.lowFood) {
            int slot = findHotbarSlot(player, foodId);
            if (slot >= 0) {
                startUsing(client, player, slot, ConsumeState.EATING, 34);
            }
        }
    }

    private static int findHotbarSlot(ClientPlayerEntity player, String itemId) {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (!stack.isEmpty() && Registries.ITEM.getId(stack.getItem()).toString().equals(itemId)) {
                return i;
            }
        }
        return -1;
    }

    private static void startUsing(MinecraftClient client, ClientPlayerEntity player,
                                   int slot, ConsumeState next, int ticks) {
        prevSlot = player.getInventory().getSelectedSlot();
        player.getInventory().setSelectedSlot(slot);
        client.interactionManager.interactItem(player, Hand.MAIN_HAND);
        client.options.useKey.setPressed(true);
        consumeState = next;
        useTicks = ticks;
    }

    static List<BlockPos> allStoragePositions(MinecraftClient client) {
        List<BlockPos> out = new ArrayList<>();
        String world = ChestTracker.worldKey(client);
        if (world.endsWith("#?")) {
            return out;
        }
        for (String s : ChestConfig.get().storageChests) {
            BlockPos p = parseWorldScoped(s, world);
            if (p != null && !out.contains(p)) out.add(p);
        }
        for (String s : ChestConfig.get().storages) {
            if (s.startsWith(world + "@")) {
                BlockPos p = parsePos(s.substring(s.indexOf('@') + 1));
                if (p != null && !out.contains(p)) out.add(p);
            }
        }
        return out;
    }

    static List<BlockPos> allSupplyPositions(MinecraftClient client) {
        List<BlockPos> out = new ArrayList<>();
        String world = ChestTracker.worldKey(client);
        if (world.endsWith("#?")) {
            return out;
        }
        for (String s : ChestConfig.get().supplyChests) {
            BlockPos p = parseWorldScoped(s, world);
            if (p != null && !out.contains(p)) out.add(p);
        }
        for (String s : ChestConfig.get().supplies) {
            if (s.startsWith(world + "@")) {
                BlockPos p = parsePos(s.substring(s.indexOf('@') + 1));
                if (p != null && !out.contains(p)) out.add(p);
            }
        }
        return out;
    }

    private static BlockPos parseWorldScoped(String entry, String currentWorld) {
        if (entry == null || entry.isBlank()) return null;
        int at = entry.lastIndexOf('@');
        if (at >= 0) {
            String savedWorld = entry.substring(0, at);
            if (!savedWorld.equals(currentWorld)) return null;
            return parsePos(entry.substring(at + 1));
        }
        return parsePos(entry);
    }

    static int countFreeMainSlots(MinecraftClient client) {
        if (client == null || client.player == null) return 27;
        int free = 0;
        for (int i = 9; i < 36; i++) {
            if (client.player.getInventory().getStack(i).isEmpty()) free++;
        }
        return free;
    }

    static int countItemEverywhere(MinecraftClient client, String itemId) {
        if (client == null || client.player == null || itemId == null || itemId.isBlank()) return 0;
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = client.player.getInventory().getStack(i);
            if (!stack.isEmpty() && Registries.ITEM.getId(stack.getItem()).toString().equals(itemId)) {
                total += stack.getCount();
            }
        }
        ItemStack off = client.player.getOffHandStack();
        if (!off.isEmpty() && Registries.ITEM.getId(off.getItem()).toString().equals(itemId)) {
            total += off.getCount();
        }
        return total;
    }

    static String extractId(String key) {
        if (key == null || key.isBlank()) return "";
        int bar = key.indexOf('|');
        return bar >= 0 ? key.substring(0, bar).trim() : key.trim();
    }

    static String formatPos(BlockPos pos) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    static BlockPos parsePos(String key) {
        if (key == null || key.isBlank()) return null;
        String[] parts = key.split(",");
        if (parts.length != 3) return null;
        try {
            return new BlockPos(Integer.parseInt(parts[0].trim()),
                    Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void say(MinecraftClient client, String text) {
        if (client != null && client.player != null) {
            client.player.sendMessage(Text.literal("§b[Warden] §f" + text), true);
        }
    }
}
