package wardenchests;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.ClientBossBar;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.hit.HitResult;
import wardenchests.mixin.BossBarHudAccessor;

/**
 * Unified PvP mode countdown (BossBar + combat + city chest opening),
 * anarchy-aware switching, and safe teleport command sender.
 * Every auto-TP waits until pvpSeconds() == 0.
 */
final class Travel {
    private static final Pattern NUMBER = Pattern.compile("(\\d+)\\s*сек");
    private static long until;
    private static long tpDelayUntilMs;
    private static net.minecraft.util.math.Vec3d tpSentPos;
    private static net.minecraft.world.World tpSentWorld;
    private static boolean wasAlive;
    private static boolean diedInPvp;
    private static boolean wasAttackPressed;
    private static long lastWaitNoticeMs;

    // Pending follow-up teleport after switching anarchy
    private static String pendingAnarchy = "";
    private static String pendingCommand = "";
    private static int pendingDelayTicks = 0;
    private static long pendingExpireMs = 0L;

    private Travel() {
    }

    static void pvpStarted() {
        long duration = Math.max(15, ChestConfig.get().pvpCooldownSeconds) * 1000L;
        until = Math.max(until, System.currentTimeMillis() + duration);
    }

    static void pvpStartedChest() {
        until = Math.max(until, System.currentTimeMillis() + 30_000L);
    }

    static int pvpSeconds() {
        return (int) Math.max(0, (until - System.currentTimeMillis() + 999L) / 1000L);
    }

    static int tpWaitSeconds() {
        return (int) Math.max(0, (tpDelayUntilMs - System.currentTimeMillis() + 999L) / 1000L);
    }

    static boolean isTpWaiting() {
        return tpWaitSeconds() > 0;
    }

    static boolean isInPvp() {
        return pvpSeconds() > 0;
    }

    static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null) {
            wasAttackPressed = false;
            clearPending();
            return;
        }
        if (!player.isAlive() || client.currentScreen instanceof net.minecraft.client.gui.screen.DeathScreen) {
            if (wasAlive) {
                wasAlive = false;
                if (until > System.currentTimeMillis()) {
                    diedInPvp = true;
                }
                until = 0; // death ends PvP mode
            }
            tpDelayUntilMs = 0;
            tpSentPos = null;
            tpSentWorld = null;
            wasAttackPressed = false;
            clearPending();
            return;
        }
        if (!wasAlive) {
            wasAlive = true;
            if (diedInPvp) {
                // Server requires a 10s wait after dying in combat before any teleport
                tpDelayUntilMs = System.currentTimeMillis() + 10_000L;
                diedInPvp = false;
            }
        }
        // Clear TP delay immediately if teleport actually happened (works for 0s..7s TP delays)
        if (tpDelayUntilMs > 0 && tpSentPos != null) {
            boolean worldChanged = client.world != tpSentWorld;
            double jumped = player.getEntityPos().distanceTo(tpSentPos);
            if (worldChanged || jumped > 15.0) {
                tpDelayUntilMs = 0;
                tpSentPos = null;
                tpSentWorld = null;
            }
        }

        boolean attackPressed = client.options.attackKey.isPressed();
        if (attackPressed && !wasAttackPressed && client.crosshairTarget != null
                && client.crosshairTarget.getType() == HitResult.Type.ENTITY) {
            pvpStarted();
        }
        wasAttackPressed = attackPressed;

        DamageSource source = player.getRecentDamageSource();
        if (player.hurtTime > 0 && source != null && source.getAttacker() instanceof PlayerEntity other
                && other != player) {
            pvpStarted();
        }
        for (ClientBossBar bar : ((BossBarHudAccessor) client.inGameHud.getBossBarHud())
                .wardenChests$getBars().values()) {
            String name = bar.getName().getString().replaceAll("§.", "").toLowerCase(Locale.ROOT);
            Matcher m = NUMBER.matcher(name);
            if ((name.contains("pvp") || name.contains("пвп")) && m.find()) {
                until = System.currentTimeMillis() + Integer.parseInt(m.group(1)) * 1000L;
            }
        }

        // Execute queued command once we arrive on the target anarchy and both PvP & TP delays are clear
        if (!pendingCommand.isEmpty()) {
            if (System.currentTimeMillis() > pendingExpireMs) {
                clearPending();
                return;
            }
            if (pendingDelayTicks > 0) {
                pendingDelayTicks--;
                return;
            }
            String curAnarchy = ChestTracker.currentAnarchy(client);
            String targetDigits = extractDigits(pendingAnarchy);
            boolean arrived = targetDigits.isEmpty() || targetDigits.equals(curAnarchy);
            if (arrived && pvpSeconds() == 0 && !isTpWaiting()) {
                String cmd = pendingCommand;
                clearPending();
                send(client, cmd, false);
            }
        }
    }

    /** Sends a command, optionally switching to the specified anarchy first (e.g. "204" or "/an204"). */
    static boolean sendWithAnarchy(MinecraftClient client, String anarchy, String command, boolean allowDuringPvp) {
        if (client == null || client.player == null || client.getNetworkHandler() == null) {
            return false;
        }
        String aRaw = anarchy == null ? "" : anarchy.trim();
        String cRaw = command == null ? "" : command.trim();
        if (aRaw.isEmpty()) {
            return send(client, cRaw, allowDuringPvp);
        }
        if (!allowDuringPvp && (pvpSeconds() > 0 || isTpWaiting())) {
            notifyWaiting(client, aRaw + " → " + cRaw);
            return false;
        }
        String curAnarchy = ChestTracker.currentAnarchy(client);
        String targetDigits = extractDigits(aRaw);
        if (!targetDigits.isEmpty() && targetDigits.equals(curAnarchy)) {
            return send(client, cRaw, allowDuringPvp);
        }
        // Switch anarchy first, then queue the follow-up command
        String switchCmd = aRaw.startsWith("/") ? aRaw : "/an" + targetDigits;
        if (!send(client, switchCmd, allowDuringPvp)) {
            return false;
        }
        if (!cRaw.isEmpty()) {
            pendingAnarchy = aRaw;
            pendingCommand = cRaw;
            pendingDelayTicks = 35; // allow scoreboard/world switch
            pendingExpireMs = System.currentTimeMillis() + 20_000L;
            client.player.sendMessage(
                    Text.literal("§b[Warden] §fПерехожу на анархию " + aRaw + " → затем " + cRaw), true);
        }
        return true;
    }

    static boolean send(MinecraftClient client, String command) {
        return send(client, command, false);
    }

    static boolean send(MinecraftClient client, String command, boolean allowDuringPvp) {
        if (client == null || client.player == null || client.getNetworkHandler() == null) {
            return false;
        }
        String raw = command == null ? "" : command.trim();
        if (raw.isEmpty()) {
            client.player.sendMessage(Text.literal("Команда не задана: J → База и авто → Команды"), true);
            return false;
        }
        if (!allowDuringPvp && (pvpSeconds() > 0 || isTpWaiting())) {
            notifyWaiting(client, raw);
            return false;
        }
        boolean sent = false;
        for (String part : raw.split(";")) {
            String text = part.trim().replaceFirst("^/+", "");
            if (!text.isEmpty()) {
                client.getNetworkHandler().sendChatCommand(text);
                sent = true;
            }
        }
        if (sent) {
            // Max 7s server teleport warmup; clears immediately once player actually teleports
            tpSentPos = client.player.getEntityPos();
            tpSentWorld = client.world;
            tpDelayUntilMs = System.currentTimeMillis() + 7_000L;
        }
        return sent;
    }

    private static String extractDigits(String s) {
        if (s == null) return "";
        Matcher m = Pattern.compile("(\\d+)").matcher(s);
        return m.find() ? m.group(1) : "";
    }

    private static void clearPending() {
        pendingAnarchy = "";
        pendingCommand = "";
        pendingDelayTicks = 0;
        pendingExpireMs = 0L;
    }

    static void notifyWaiting(MinecraftClient client, String action) {
        if (client == null || client.player == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastWaitNoticeMs >= 2000L) {
            lastWaitNoticeMs = now;
            if (pvpSeconds() > 0) {
                client.player.sendMessage(
                        Text.literal("§cPvP " + pvpSeconds() + "с §7— жду перед: " + action), true);
            } else {
                client.player.sendMessage(
                        Text.literal("§eЗадержка ТП " + tpWaitSeconds() + "с §7— жду перед: " + action), true);
            }
        }
    }

    static void render(DrawContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        int pvp = pvpSeconds();
        if (pvp > 0) {
            String text = "PvP " + pvp + "с";
            int cx = context.getScaledWindowWidth() / 2;
            int y = context.getScaledWindowHeight() - 96;
            UiTheme.badge(context, client.textRenderer, cx - (client.textRenderer.getWidth(text) + 12) / 2, y,
                    text, 0xFFFF5555, 0xD03A0B0B);
        }
    }
}
