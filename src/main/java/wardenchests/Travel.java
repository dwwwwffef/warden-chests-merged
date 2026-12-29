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
 * Unified PvP mode countdown (BossBar + combat + city chest opening)
 * and safe teleport command sender. Every auto-TP waits until pvpSeconds() == 0.
 */
final class Travel {
    private static final Pattern NUMBER = Pattern.compile("(\\d+)\\s*сек");
    private static long until;
    private static boolean wasAttackPressed;
    private static long lastWaitNoticeMs;

    private Travel() {
    }

    /** A city chest was opened or combat started. */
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

    static boolean isInPvp() {
        return pvpSeconds() > 0;
    }

    static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || !player.isAlive()) {
            until = 0;
            wasAttackPressed = false;
            return;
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
        // Server bossbar countdown is authoritative when present.
        for (ClientBossBar bar : ((BossBarHudAccessor) client.inGameHud.getBossBarHud())
                .wardenChests$getBars().values()) {
            String name = bar.getName().getString().replaceAll("§.", "").toLowerCase(Locale.ROOT);
            Matcher m = NUMBER.matcher(name);
            if ((name.contains("pvp") || name.contains("пвп")) && m.find()) {
                until = System.currentTimeMillis() + Integer.parseInt(m.group(1)) * 1000L;
            }
        }
    }

    /** Sends a command only if pvpSeconds() == 0. Returns true if sent. */
    static boolean send(MinecraftClient client, String command) {
        return send(client, command, false);
    }

    /** Sends one command or a ';'-separated chain only if pvpSeconds() == 0. Returns true if sent. */
    static boolean send(MinecraftClient client, String command, boolean allowDuringPvp) {
        if (client == null || client.player == null || client.getNetworkHandler() == null) {
            return false;
        }
        String raw = command == null ? "" : command.trim();
        if (raw.isEmpty()) {
            client.player.sendMessage(Text.literal("Команда не задана: J → База… → Команды"), true);
            return false;
        }
        if (!allowDuringPvp && pvpSeconds() > 0) {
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
        return sent;
    }

    static void notifyWaiting(MinecraftClient client, String action) {
        if (client == null || client.player == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastWaitNoticeMs >= 2000L) {
            lastWaitNoticeMs = now;
            client.player.sendMessage(
                    Text.literal("§cPvP " + pvpSeconds() + "с §7— жду перед: " + action), true);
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
