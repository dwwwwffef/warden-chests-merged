package wardenchests;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Always-on continuous learner of the player's human walking & camera style.
 * Captures subtle human imperfections (turn speed variance, overshoot, micro-sway,
 * jump cadence, cruise pitch, strafe weave) while strictly filtering out junk
 * (standing still, spinning in place, AFK wiggling, wild flicks, teleports).
 */
final class HumanStyle {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int WINDOW_TICKS = 15;

    static final class Profile {
        long acceptedSamples;
        long filteredJunk;
        long spinFiltered;
        long idleFiltered;

        // Running averages of the player's real movement/camera signature
        double turnSpeedMean = 12.5;     // degrees/tick during purposeful turns
        double turnSpeedSpread = 4.2;
        double yawJitter = 0.55;         // subtle human micro-sway while walking straight
        double pitchJitter = 0.35;
        double cruisePitch = 4.5;        // typical vertical look angle while running
        double cruisePitchSpread = 5.0;
        double overshootRate = 0.18;     // chance to slightly overshoot a big turn
        double overshootDeg = 3.6;
        double sprintJumpChance = 0.08;  // chance to jump on flat ground while sprinting
        double avgJumpInterval = 22.0;   // ticks between sprint-jumps
        double strafeWeaveRate = 0.14;   // tendency to micro-strafe during small corrections
        double pauseChance = 0.012;      // natural brief micro-hesitations
    }

    private static Profile profile = new Profile();
    private static boolean dirty;
    private static int ticks;

    // Sliding window for junk filtering
    private record MotionSample(Vec3d pos, float yawDeltaAbs, float yawDeltaSigned, float pitchDelta) {
    }

    private static final Deque<MotionSample> WINDOW = new ArrayDeque<>();
    private static Vec3d lastPos;
    private static float lastYaw;
    private static float lastPitch;
    private static boolean hadPrev;
    private static float prevYawSign;
    private static int ticksSinceJump = 0;

    private HumanStyle() {
    }

    static Profile get() {
        return profile;
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("warden_human_style.json");
    }

    static void load() {
        try {
            if (Files.exists(file())) {
                Profile loaded = GSON.fromJson(Files.readString(file(), StandardCharsets.UTF_8), Profile.class);
                if (loaded != null) {
                    profile = loaded;
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[warden_chests] Cannot load human style: " + e);
        }
    }

    static void saveAsync() {
        String json = GSON.toJson(profile);
        new Thread(() -> {
            synchronized (GSON) {
                try {
                    Files.writeString(file(), json, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    System.err.println("[warden_chests] Cannot save human style: " + e);
                }
            }
        }, "warden-style-save").start();
    }

    /** Quality progress from 0.0 to 1.0 based on accepted samples & natural variety. */
    static float quality() {
        double n = profile.acceptedSamples;
        if (n <= 0) return 0.0f;
        // Saturates smoothly: 200 samples ~ 40%, 800 ~ 70%, 2500+ ~ 95-100%
        double score = 1.0 - Math.exp(-n / 900.0);
        return (float) Math.max(0.0, Math.min(1.0, score));
    }

    static int qualityPercent() {
        return Math.round(quality() * 100.0f);
    }

    static String qualityLabel() {
        int pct = qualityPercent();
        if (pct < 20) return "Сбор базы";
        if (pct < 50) return "Обучается";
        if (pct < 80) return "Уверенно";
        return "Копирка";
    }

    static void reset() {
        profile = new Profile();
        dirty = true;
        saveAsync();
    }

    /** Always-on tick: learns only when player is walking manually with clean movement. */
    static void tick(MinecraftClient client) {
        ticks++;
        if (dirty && ticks % 600 == 0) {
            saveAsync();
            dirty = false;
        }
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.currentScreen != null || !player.isAlive()
                || player.hasVehicle() || player.isGliding() || player.getAbilities().flying) {
            hadPrev = false;
            WINDOW.clear();
            return;
        }
        // Never learn from our own auto-walker imitation!
        if (HumanWalker.isDriving()) {
            hadPrev = false;
            WINDOW.clear();
            return;
        }

        Vec3d pos = new Vec3d(player.getX(), player.getY(), player.getZ());
        float yaw = player.getYaw();
        float pitch = player.getPitch();

        if (!hadPrev) {
            lastPos = pos;
            lastYaw = yaw;
            lastPitch = pitch;
            hadPrev = true;
            return;
        }

        double dx = pos.x - lastPos.x;
        double dz = pos.z - lastPos.z;
        double dy = pos.y - lastPos.y;
        double horizSpeed = Math.hypot(dx, dz);
        float dYaw = MathHelper.wrapDegrees(yaw - lastYaw);
        float dPitch = pitch - lastPitch;
        float dYawAbs = Math.abs(dYaw);

        lastPos = pos;
        lastYaw = yaw;
        lastPitch = pitch;
        ticksSinceJump++;

        // Ignore teleports / server knockback spikes
        if (horizSpeed > 2.5 || Math.abs(dy) > 2.5 || dYawAbs > 55.0f) {
            profile.filteredJunk++;
            WINDOW.clear();
            dirty = true;
            return;
        }

        // Standing still or micro-wiggling in place -> filter as idle junk
        if (horizSpeed < 0.045) {
            profile.idleFiltered++;
            profile.filteredJunk++;
            WINDOW.clear();
            return;
        }

        WINDOW.addLast(new MotionSample(pos, dYawAbs, dYaw, dPitch));
        while (WINDOW.size() > WINDOW_TICKS) {
            WINDOW.removeFirst();
        }

        // Need a small window to detect spinning in place ("кручусь по приколу")
        if (WINDOW.size() >= WINDOW_TICKS) {
            double totalYaw = 0.0;
            Vec3d oldest = WINDOW.peekFirst().pos();
            for (MotionSample s : WINDOW) {
                totalYaw += s.yawDeltaAbs();
            }
            double netMove = Math.hypot(pos.x - oldest.x, pos.z - oldest.z);
            if (totalYaw > 90.0 && netMove < 1.35) {
                profile.spinFiltered++;
                profile.filteredJunk++;
                dirty = true;
                return;
            }
        }

        // Clean purposeful walking sample! Update EMA parameters.
        double alpha = profile.acceptedSamples < 80 ? 0.08 : 0.015;
        profile.acceptedSamples++;
        dirty = true;

        if (dYawAbs >= 1.5f && dYawAbs <= 38.0f) {
            profile.turnSpeedMean = lerp(profile.turnSpeedMean, dYawAbs, alpha);
            profile.turnSpeedSpread = lerp(profile.turnSpeedSpread,
                    Math.abs(dYawAbs - profile.turnSpeedMean), alpha);

            // Detect slight turn overshoot (sign reversal right after a turn)
            float sign = Math.signum(dYaw);
            if (prevYawSign != 0.0f && sign != prevYawSign && dYawAbs <= 12.0f) {
                profile.overshootRate = lerp(profile.overshootRate, 1.0, alpha * 2.0);
                profile.overshootDeg = lerp(profile.overshootDeg, dYawAbs, alpha * 2.0);
            } else {
                profile.overshootRate = lerp(profile.overshootRate, 0.0, alpha * 0.25);
            }
            prevYawSign = sign;
        } else if (dYawAbs < 1.5f) {
            // Walking relatively straight -> learn subtle human micro-sway
            profile.yawJitter = lerp(profile.yawJitter, dYawAbs, alpha);
            profile.pitchJitter = lerp(profile.pitchJitter, Math.min(3.5, Math.abs(dPitch)), alpha);
            profile.cruisePitch = lerp(profile.cruisePitch, MathHelper.clamp(pitch, -20.0, 25.0), alpha);
            profile.cruisePitchSpread = lerp(profile.cruisePitchSpread,
                    Math.abs(pitch - profile.cruisePitch), alpha);
        }

        // Learn sprint-jump rhythm
        if (player.isSprinting() && !player.isOnGround() && player.getVelocity().y > 0.2 && ticksSinceJump > 6) {
            profile.avgJumpInterval = lerp(profile.avgJumpInterval, Math.min(60, ticksSinceJump), alpha * 2.0);
            profile.sprintJumpChance = lerp(profile.sprintJumpChance, 1.0, alpha);
            ticksSinceJump = 0;
        } else if (player.isSprinting() && player.isOnGround()) {
            profile.sprintJumpChance = lerp(profile.sprintJumpChance, 0.0, alpha * 0.15);
        }

        // Learn strafe weave frequency
        boolean strafing = client.options.leftKey.isPressed() || client.options.rightKey.isPressed();
        if (client.options.forwardKey.isPressed()) {
            profile.strafeWeaveRate = lerp(profile.strafeWeaveRate, strafing ? 1.0 : 0.0, alpha * 0.5);
        }
    }

    private static double lerp(double current, double target, double alpha) {
        return current + (target - current) * alpha;
    }
}
