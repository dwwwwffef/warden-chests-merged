package wardenchests;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.block.AbstractChestBlock;
import net.minecraft.block.BarrelBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.world.RaycastContext;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.Hand;
import net.minecraft.client.network.ClientPlayerEntity;

/**
 * Takes the remembered items out of a chest, one stack at a time. It only works in a window that
 * opened right after using a chest block, so auctions and server menus are never clicked.
 */
final class Loot {
    private static final long OPENING = 3000L;
    private static final long CLOSE_AFTER = 250L;
    private static final long EMPTY_WAIT = 600L;
    private static long used;
    private static boolean usedInZone;
    private static int chestWindow = -1;
    private static boolean windowInZone;
    private static BlockPos usedPos;
    private static BlockPos windowPos;
    private static boolean usedByMod;
    private static boolean windowByMod; // opened by the mod itself, so it closes it too
    /** Since when each ready chest has had no timer over it. */
    private static final Map<BlockPos, Long> BARE = new HashMap<>();
    private static final long AFTER_TIMER = 250L; // the hologram must stay gone, not just blink
    private static BlockPos turningTo;
    private static Vec3d turningAimTarget;
    private static float lastTurnDYaw;
    private static float lastTurnDPitch;
    private static boolean modInteracting;
    /** Chests already opened: {their readyAt then, when}. */
    private static final Map<BlockPos, long[]> OPENED = new HashMap<>();
    private static long taken;
    private static long opened;
    /** How often each slot has been tried: a full inventory must not mean clicking forever. */
    private static final Map<Integer, Integer> TRIES = new HashMap<>();

    private Loot() {
    }

    static void register() {
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (world.isClient()) {
                BlockPos pos = hit.getBlockPos();
                Block block = world.getBlockState(pos).getBlock();
                if (block instanceof AbstractChestBlock<?> || block instanceof BarrelBlock) {
                    used = System.currentTimeMillis();
                    usedByMod = false;
                    usedPos = pos;
                    usedInZone = ChestTracker.inZone(pos.getX(), pos.getY(), pos.getZ());
                    if (!modInteracting && !HumanWalker.isDriving() && !AutoActions.isBusy()
                            && !ChestConfig.get().autoOpen && !ChestConfig.get().autoTurn
                            && player instanceof ClientPlayerEntity cp) {
                        HumanStyle.recordChestOpen(cp, pos, hit);
                    }
                }
            }
            return ActionResult.PASS;
        });
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof GenericContainerScreen chest) || !ChestConfig.get().warden) {
                return;
            }
            int window = chest.getScreenHandler().syncId;
            if (System.currentTimeMillis() - used < OPENING) {
                used = 0;
                chestWindow = window;
                windowInZone = usedInZone;
                windowPos = usedPos;
                windowByMod = usedByMod;
                usedByMod = false;
                TRIES.clear();
                opened = System.currentTimeMillis();
                if (windowInZone) {
                    Travel.pvpStartedChest(); // opening a city chest turns PvP mode on
                }
            }
            if (window != chestWindow) {
                if (ChestConfig.get().debug && client.player != null) {
                    client.player.sendMessage(Text.literal("§e[Warden] Окно не распознано как сундук: клик по сундуку "
                            + (used == 0 ? "не замечен" : (System.currentTimeMillis() - used) + " мс назад")), false);
                }
                return;
            }
            int x = Math.max(2, width / 2 - 88 - 98);
            int y = Math.max(2, height / 2 - 70);
            boolean bl = ChestConfig.get().lootBlacklistMode;
            Screens.getButtons(screen).add(ButtonWidget.builder(Text.literal(bl ? "Всё в ЧС" : "Запомнить всё"),
                    b -> rememberChest(client, chest.getScreenHandler())).dimensions(x, y, 94, 20).build());
            Screens.getButtons(screen).add(ButtonWidget.builder(Text.literal(bl ? "В ЧС из руки" : "Из руки"),
                    b -> rememberHand(client)).dimensions(x, y + 24, 94, 20).build());
            Screens.getButtons(screen).add(ButtonWidget.builder(autoLabel(), b -> {
                ChestConfig.get().autoLoot = !ChestConfig.get().autoLoot;
                ChestConfig.save();
                TRIES.clear();
                b.setMessage(autoLabel());
            }).dimensions(x, y + 48, 94, 20).build());
            if (!(ChestConfig.get().zone && windowInZone)) {
                Screens.getButtons(screen).add(ButtonWidget.builder(storageLabel(client), b -> {
                    toggleStorage(client);
                    b.setMessage(storageLabel(client));
                }).dimensions(x, y + 72, 94, 20).build());
                Screens.getButtons(screen).add(ButtonWidget.builder(supplyLabel(client), b -> {
                    toggleSupply(client);
                    b.setMessage(supplyLabel(client));
                }).dimensions(x, y + 96, 94, 20).build());
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(Loot::tick);
    }

    /** The names under which the chest of the open window is stored: one, or two for a double chest. */
    private static List<String> places(MinecraftClient client) {
        List<String> places = new ArrayList<>();
        if (client.world == null || windowPos == null) {
            return places;
        }
        String world = ChestTracker.worldKey(client);
        if (world.endsWith("#?")) {
            return places;
        }
        places.add(world + "@" + ChestConfig.spot(windowPos.getX(), windowPos.getY(), windowPos.getZ()));
        BlockState state = client.world.getBlockState(windowPos);
        if (state.getBlock() instanceof ChestBlock && state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE) {
            BlockPos other = windowPos.offset(ChestBlock.getFacing(state));
            places.add(world + "@" + ChestConfig.spot(other.getX(), other.getY(), other.getZ()));
        }
        return places;
    }

    private static boolean isStorage(MinecraftClient client) {
        return places(client).stream().anyMatch(ChestConfig.get().storages::contains);
    }

    private static Text storageLabel(MinecraftClient client) {
        return Text.literal(isStorage(client) ? "§cЗабыть сундук" : "§aЗапомнить сундук");
    }

    private static void toggleStorage(MinecraftClient client) {
        List<String> places = places(client);
        if (isStorage(client)) {
            places.forEach(ChestConfig.get().storages::remove);
            say(client, "Сундук забыт");
        } else if (!places.isEmpty()) {
            ChestConfig.get().storages.addAll(places);
            say(client, "Сюда буду складывать ценное");
        }
        ChestConfig.save();
        TRIES.clear();
    }

    private static boolean isSupply(MinecraftClient client) {
        return places(client).stream().anyMatch(ChestConfig.get().supplies::contains);
    }

    private static Text supplyLabel(MinecraftClient client) {
        return Text.literal(isSupply(client) ? "Снабжение: §aда" : "Снабжение: §cнет");
    }

    /** The supply chest also marks where the base of this world is. */
    private static void toggleSupply(MinecraftClient client) {
        ChestConfig config = ChestConfig.get();
        List<String> places = places(client);
        if (places.isEmpty()) {
            return;
        }
        String world = ChestTracker.worldKey(client);
        if (isSupply(client)) {
            places.forEach(config.supplies::remove);
            config.bases.remove(world);
            say(client, "Это больше не сундук снабжения");
        } else {
            config.supplies.addAll(places);
            config.bases.put(world, ChestConfig.spot(windowPos.getX(), windowPos.getY(), windowPos.getZ()));
            say(client, "Отсюда буду добирать зелья и еду, здесь база");
        }
        ChestConfig.save();
        TRIES.clear();
    }

    /** Takes one stack, or part of one, of whatever supply is short. */
    static boolean restock(MinecraftClient client, ScreenHandler handler) {
        for (Slot slot : handler.slots) {
            ItemStack stack = slot.getStack();
            if (slot.inventory == client.player.getInventory() || TRIES.getOrDefault(slot.id, 0) >= 3) {
                continue;
            }
            boolean potion = Base.isPotion(stack);
            if (!potion && !Base.isFood(stack)) {
                continue;
            }
            int missing = Base.missing(client, potion);
            if (missing == 0) {
                continue;
            }
            TRIES.merge(slot.id, 1, Integer::sum);
            if (!potion && toHotbar(client, handler, slot, missing)) {
                return true;
            }
            if (stack.getCount() <= missing) {
                if (moveToInventory(client, handler, slot)) {
                    return true;
                }
            } else if (takeSome(client, handler, slot, missing)) {
                return true;
            }
        }
        return tidyFood(client, handler);
    }

    /** The first or second hotbar slot that can take more of this food, or null. */
    private static Slot foodSlot(MinecraftClient client, ScreenHandler handler, ItemStack food) {
        for (int index = 0; index < 2; index++) {
            for (Slot slot : handler.slots) {
                ItemStack there = slot.getStack();
                if (slot.inventory == client.player.getInventory() && slot.getIndex() == index
                        && (there.isEmpty() || ItemStack.areItemsAndComponentsEqual(there, food)
                                && there.getCount() < there.getMaxCount())) {
                    return slot;
                }
            }
        }
        return null;
    }

    /** Moves up to this many of the food into the hotbar; the rest goes back where it was. */
    private static boolean toHotbar(MinecraftClient client, ScreenHandler handler, Slot from, int number) {
        ItemStack stack = from.getStack();
        Slot target = handler.getCursorStack().isEmpty() ? foodSlot(client, handler, stack) : null;
        if (target == null) {
            return false;
        }
        int room = stack.getMaxCount() - target.getStack().getCount();
        int count = Math.min(number, Math.min(room, stack.getCount()));
        click(client, handler, from, SlotActionType.PICKUP);
        for (int i = 0; i < count; i++) {
            client.interactionManager.clickSlot(handler.syncId, target.id, 1, SlotActionType.PICKUP, client.player);
        }
        if (!handler.getCursorStack().isEmpty()) {
            click(client, handler, from, SlotActionType.PICKUP);
        }
        return true;
    }

    /** Food that ended up elsewhere in the inventory is brought to the first two slots. */
    private static boolean tidyFood(MinecraftClient client, ScreenHandler handler) {
        for (Slot slot : handler.slots) {
            if (slot.inventory == client.player.getInventory() && slot.getIndex() >= 2 && slot.getIndex() < 36
                    && Base.isFood(slot.getStack())
                    && toHotbar(client, handler, slot, slot.getStack().getCount())) {
                return true;
            }
        }
        return false;
    }

    /** Picks a stack up, drops the wanted number one by one, and puts the rest back. */
    private static boolean takeSome(MinecraftClient client, ScreenHandler handler, Slot from, int number) {
        if (!handler.getCursorStack().isEmpty()) {
            return false;
        }
        ItemStack stack = from.getStack();
        Slot target = null;
        for (Slot slot : handler.slots) {
            if (slot.inventory != client.player.getInventory() || slot.getIndex() >= 36) {
                continue;
            }
            ItemStack there = slot.getStack();
            // A half-full stack of the same item, in the hotbar too; otherwise an empty inventory slot.
            if (!there.isEmpty() && ItemStack.areItemsAndComponentsEqual(there, stack)
                    && there.getCount() < there.getMaxCount()) {
                target = slot;
                break;
            }
            if (target == null && there.isEmpty() && main(slot)) {
                target = slot;
            }
        }
        if (target == null) {
            return false;
        }
        int room = target.getStack().isEmpty() ? stack.getMaxCount()
                : target.getStack().getMaxCount() - target.getStack().getCount();
        click(client, handler, from, SlotActionType.PICKUP);
        for (int i = 0; i < Math.min(number, room); i++) {
            client.interactionManager.clickSlot(handler.syncId, target.id, 1, SlotActionType.PICKUP, client.player);
        }
        if (!handler.getCursorStack().isEmpty()) {
            click(client, handler, from, SlotActionType.PICKUP);
        }
        return true;
    }

    static Text autoLabel() {
        return Text.literal("Автозабор: " + (ChestConfig.get().autoLoot ? "§aвкл" : "§cвыкл"));
    }

    /** What tells one kind of item from another: its type and its name, not the amount. */
    static String key(ItemStack stack) {
        return Registries.ITEM.getId(stack.getItem()) + "|" + stack.getName().getString();
    }

    private static boolean remember(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        ChestConfig config = ChestConfig.get();
        Map<String, String> target = config.lootBlacklistMode ? config.blacklist : config.valuables;
        return target.put(key(stack), stack.getName().getString()) == null;
    }

    private static void say(MinecraftClient client, String text) {
        if (client.player != null) {
            client.player.sendMessage(Text.literal(text), true);
        }
    }

    private static void rememberChest(MinecraftClient client, ScreenHandler handler) {
        int added = 0;
        for (Slot slot : handler.slots) {
            if (slot.inventory != client.player.getInventory() && remember(slot.getStack())) {
                added++;
            }
        }
        ChestConfig.save();
        TRIES.clear();
        say(client, (ChestConfig.get().lootBlacklistMode ? "В ЧС добавлено: " : "Запомнено новых вещей: ") + added);
    }

    static void rememberHand(MinecraftClient client) {
        ItemStack stack = client.player.getMainHandStack();
        if (stack.isEmpty()) {
            say(client, "В руке пусто");
            return;
        }
        remember(stack);
        ChestConfig.save();
        TRIES.clear();
        say(client, (ChestConfig.get().lootBlacklistMode ? "В ЧС: " : "Запомнено: ") + stack.getName().getString());
    }

    private static void tick(MinecraftClient client) {
        ChestConfig config = ChestConfig.get();
        openReady(client);
        if (!config.warden || client.player == null
                || !(client.currentScreen instanceof GenericContainerScreen screen)
                || screen.getScreenHandler().syncId != chestWindow) {
            return;
        }
        boolean storage = isStorage(client);
        boolean supply = isSupply(client);
        if (!storage && !supply && (!windowByMod && !config.autoLoot || !windowInZone)) {
            return;
        }
        long now = System.currentTimeMillis();
        int delay = Math.max(50, Math.min(1000, config.lootDelayMs));
        // Ticks are 50 ms apart and never exactly on time, hence the small allowance.
        if (now - taken < delay - 10) {
            return;
        }
        ScreenHandler handler = screen.getScreenHandler();
        for (Slot slot : handler.slots) {
            ItemStack stack = slot.getStack();
            boolean mine = slot.inventory == client.player.getInventory();
            // Putting away takes from the inventory, never from the hotbar; looting takes from the chest.
            if (supply && !storage) {
                break; // only supplies come out of the supply chest
            }
            // Supplies are kept even if they are also on the list of valuables.
            boolean wrongSide = storage ? !mine || !main(slot) || Base.isPotion(stack) || Base.isFood(stack) : mine;
            boolean match = storage
                    ? (config.lootBlacklistMode ? wanted(stack) && Route.keyKind(stack) == 0
                            : config.valuables.containsKey(key(stack)) || LootRules.listed(stack))
                    : wanted(stack);
            if (wrongSide || stack.isEmpty() || !match || TRIES.getOrDefault(slot.id, 0) >= 3) {
                continue;
            }
            TRIES.merge(slot.id, 1, Integer::sum);
            if (storage) {
                // Shift-click: the whole stack into the chest.
                click(client, handler, slot, SlotActionType.QUICK_MOVE);
            } else if (!moveToInventory(client, handler, slot)) {
                continue; // no room for this one, another may still fit a half-full stack
            }
            taken = now;
            return;
        }
        if (supply && restock(client, handler)) {
            taken = now;
            return;
        }
        if (storage || supply) {
            return;
        }
        // Items may arrive a moment after the window, so wait a little before closing it.
        boolean done = (taken > opened ? now - taken >= CLOSE_AFTER : now - opened >= EMPTY_WAIT)
                && handler.slots.stream().noneMatch(s -> s.inventory != client.player.getInventory()
                        && !s.getStack().isEmpty() && wanted(s.getStack()));
        // A chest the mod opened is also left when nothing more can be taken (a full inventory).
        boolean stuck = windowByMod && now - Math.max(taken, opened) >= 2000;
        if (stuck || done && (windowByMod || config.autoClose && (!config.valuables.isEmpty() || LootRules.active()))) {
            client.player.closeHandledScreen();
        }
    }

    /** What gets taken out of a chest: delegated to LootRules (blacklist or whitelist mode, keys always). */
    private static boolean wanted(ItemStack stack) {
        return LootRules.wanted(stack);
    }

    /**
     * Opens an ordinary chest or barrel of the city once the timer over it is gone, if it is in
     * view and within reach; with turning on, looks towards it first. Trial chests are left to
     * the player.
     */
    private static void openReady(MinecraftClient client) {
        ChestConfig config = ChestConfig.get();
        ClientPlayerEntity player = client.player;
        if (!config.warden || !config.autoOpen || !config.zone || player == null || client.world == null
                || client.currentScreen != null || player.isSneaking() || player.isUsingItem()
                || AutoActions.isBusy()) {
            BARE.clear();
            turningTo = null;
            lastTurnDYaw = 0.0F;
            lastTurnDPitch = 0.0F;
            return;
        }
        String world = ChestTracker.worldKey(client);
        long now = System.currentTimeMillis();
        Vec3d eye = player.getEyePos();
        Vec3d look = player.getRotationVec(1.0F);
        ChestConfig.Chest best = null;
        BlockHitResult bestHit = null;
        double bestAhead = -2;
        for (ChestConfig.Chest chest : config.chests) {
            BlockPos pos = new BlockPos(chest.x, chest.y, chest.z);
            Vec3d centre = Vec3d.ofCenter(pos);
            if (!chest.world.equals(world) || chest.trial || "ender".equals(chest.kind) || chest.open
                    || !ChestTracker.lootable(chest) || ChestTracker.hasHologram(pos) || eye.distanceTo(centre) > 6
                    || !ChestTracker.inZone(chest.x, chest.y, chest.z)
                    || config.trialSpots.contains(ChestConfig.spot(chest.x, chest.y, chest.z))) {
                BARE.remove(pos);
                continue;
            }
            long since = BARE.computeIfAbsent(pos, p -> now);
            long[] before = OPENED.get(pos);
            if (now - since < AFTER_TIMER
                    || before != null && Math.abs(before[0] - chest.readyAt) < 5000 && now - before[1] < 5 * 60_000L) {
                continue;
            }
            // Nothing in between and close enough to use.
            BlockHitResult hit = client.world.raycast(new RaycastContext(eye, centre,
                    RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos)
                    || eye.distanceTo(hit.getPos()) > player.getBlockInteractionRange()) {
                continue;
            }
            double ahead = centre.subtract(eye).normalize().dotProduct(look);
            // Without turning only what is already in front counts.
            if ((config.autoTurn || ahead > 0.7) && (ahead > bestAhead || pos.equals(turningTo))) {
                best = chest;
                bestHit = hit;
                bestAhead = pos.equals(turningTo) ? 2 : ahead;
            }
        }
        if (best == null) {
            turningTo = null;
            turningAimTarget = null;
            lastTurnDYaw = 0.0F;
            lastTurnDPitch = 0.0F;
            return;
        }
        BlockPos pos = bestHit.getBlockPos();
        if (config.autoTurn) {
            if (!pos.equals(turningTo) || turningAimTarget == null) {
                turningAimTarget = HumanStyle.sampleChestAimTarget(pos);
            }
            if (!turnTowards(player, pos, turningAimTarget.subtract(eye))) {
                return;
            }
        }
        turningTo = null;
        turningAimTarget = null;
        lastTurnDYaw = 0.0F;
        lastTurnDPitch = 0.0F;
        OPENED.put(pos, new long[] {best.readyAt, now});
        modInteracting = true;
        try {
            client.interactionManager.interactBlock(player, Hand.MAIN_HAND, bestHit);
            player.swingHand(Hand.MAIN_HAND);
        } finally {
            modInteracting = false;
        }
        usedByMod = true; // after the call: using a block marks it as the player's
    }

    private static final Flick FLICK = new Flick();

    /** True while Loot auto-turn is actively rotating the camera toward a chest. */
    static boolean isTurning() {
        return turningTo != null;
    }

    /** One tick of learned human-style turning; true once the chest is straight ahead. */
    private static boolean turnTowards(ClientPlayerEntity player, BlockPos pos, Vec3d to) {
        if (!pos.equals(turningTo)) {
            turningTo = pos;
            FLICK.reset();
            lastTurnDYaw = 0.0F;
            lastTurnDPitch = 0.0F;
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z)));
        float dy = MathHelper.wrapDegrees(yaw - player.getYaw());
        float dp = pitch - player.getPitch();
        double left = Math.hypot(dy, dp);

        float maxYaw = Math.min(Math.min(HumanStyle.sampleChestTurnYawSpeed(Math.abs(dy)), HumanStyle.yawMaxPerTick()), 8.0F);
        float maxPitch = Math.min(HumanStyle.sampleChestTurnPitchSpeed(Math.abs(dp)), HumanStyle.pitchMaxPerTick());
        float maxYawAccel = Math.min(HumanStyle.turnMaxYawAccel(), 2.0F);
        float maxPitchAccel = Math.min(HumanStyle.turnMaxPitchAccel(), 1.0F);

        float targetDYaw = Math.abs(dy) < 0.6F ? 0.0F
                : MathHelper.clamp(dy * HumanStyle.turnYawGain(), -maxYaw, maxYaw);
        float targetDPitch = Math.abs(dp) < 0.6F ? 0.0F
                : MathHelper.clamp(dp * HumanStyle.turnPitchGain(), -maxPitch, maxPitch);

        float dYaw = MathHelper.lerp(0.42F, lastTurnDYaw, targetDYaw);
        float dPitch = MathHelper.lerp(0.38F, lastTurnDPitch, targetDPitch);
        dYaw = MathHelper.clamp(dYaw, lastTurnDYaw - maxYawAccel, lastTurnDYaw + maxYawAccel);
        dPitch = MathHelper.clamp(dPitch, lastTurnDPitch - maxPitchAccel, lastTurnDPitch + maxPitchAccel);

        if (Math.abs(dYaw) > Math.abs(dy)) dYaw = dy;
        if (Math.abs(dPitch) > Math.abs(dp)) dPitch = dp;
        dYaw = MathHelper.clamp(dYaw, -HumanStyle.yawMaxPerTick(), HumanStyle.yawMaxPerTick());
        dPitch = MathHelper.clamp(dPitch, -HumanStyle.pitchMaxPerTick(), HumanStyle.pitchMaxPerTick());

        float flick = FLICK.step(dy);
        if (!Float.isNaN(flick)) {
            flick = MathHelper.clamp(flick, -Math.min(maxYaw, 8.0F), Math.min(maxYaw, 8.0F));
            dYaw = MathHelper.clamp(flick, lastTurnDYaw - maxYawAccel, lastTurnDYaw + maxYawAccel);
        }

        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null) {
            double sens = client.options.getMouseSensitivity().getValue();
            double f = sens * 0.6 + 0.2;
            float gcd = (float) (f * f * f * 1.2);
            if (gcd > 0.0001F) {
                dYaw = Math.round(dYaw / gcd) * gcd;
                dPitch = Math.round(dPitch / gcd) * gcd;
            }
        }
        lastTurnDYaw = dYaw;
        lastTurnDPitch = dPitch;
        player.setYaw(player.getYaw() + dYaw);
        player.setPitch(MathHelper.clamp(player.getPitch() + dPitch, -89.0F, 89.0F));
        return left <= HumanStyle.chestLookSlackDeg();
    }

    /** The three rows of the inventory above the hotbar. */
    private static boolean main(Slot slot) {
        return slot.getIndex() >= 9 && slot.getIndex() < 36;
    }

    private static void click(MinecraftClient client, ScreenHandler handler, Slot slot, SlotActionType action) {
        client.interactionManager.clickSlot(handler.syncId, slot.id, 0, action, client.player);
    }

    /**
     * Carries a stack from the chest into the inventory, filling it from the top left corner, so
     * the hotbar stays free. False when nothing of it fits.
     */
    private static boolean moveToInventory(MinecraftClient client, ScreenHandler handler, Slot from) {
        if (!handler.getCursorStack().isEmpty()) {
            return false;
        }
        ItemStack stack = from.getStack();
        List<Slot> targets = new ArrayList<>();
        // Trial keys go to the third hotbar slot, ominous ones to the fourth, if it can take them.
        int key = Route.keyKind(stack);
        // Half-full stacks of the same item first, then empty places.
        for (Slot slot : handler.slots) {
            if (slot.inventory == client.player.getInventory() && main(slot) && !slot.getStack().isEmpty()
                    && ItemStack.areItemsAndComponentsEqual(slot.getStack(), stack)
                    && slot.getStack().getCount() < slot.getStack().getMaxCount()) {
                targets.add(slot);
            }
        }
        for (Slot slot : handler.slots) {
            if (slot.inventory == client.player.getInventory() && main(slot) && slot.getStack().isEmpty()) {
                targets.add(slot);
            }
        }
        targets.sort(Comparator.<Slot>comparingInt(s -> s.getStack().isEmpty() ? 1 : 0)
                .thenComparingInt(Slot::getIndex));
        if (key != 0) {
            for (Slot slot : handler.slots) {
                if (slot.inventory == client.player.getInventory() && slot.getIndex() == key + 1
                        && (slot.getStack().isEmpty()
                                || ItemStack.areItemsAndComponentsEqual(slot.getStack(), stack)
                                && slot.getStack().getCount() < slot.getStack().getMaxCount())) {
                    targets.add(0, slot);
                }
            }
        }
        if (targets.isEmpty()) {
            return false;
        }
        click(client, handler, from, SlotActionType.PICKUP);
        for (Slot target : targets) {
            if (handler.getCursorStack().isEmpty()) {
                break;
            }
            click(client, handler, target, SlotActionType.PICKUP);
        }
        if (!handler.getCursorStack().isEmpty()) {
            click(client, handler, from, SlotActionType.PICKUP); // the rest goes back
        }
        return true;
    }
}
