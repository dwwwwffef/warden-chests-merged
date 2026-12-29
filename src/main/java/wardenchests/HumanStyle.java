package wardenchests;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Always-on continuous learner of the player's real human walking & camera style.
 * Besides statistical averages, stores real micro-deltas (yaw/pitch/hold ticks)
 * and burst-turn snippets while strictly filtering out junk (standing, spinning,
 * wild flicks, teleports). Longer saturation window (~2400 clean ticks).
 */
final class HumanStyle {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int WINDOW_TICKS = 15;
    private static final int MAX_STRAIGHT_SNIPPETS = 240;
    private static final int MAX_TURN_BURSTS = 160;

    static final class Profile {
        long acceptedSamples;
        long filteredJunk;
        long spinFiltered;
        long idleFiltered;

        // Turn burst characteristics (quick discrete mouse flicks, NOT constant gliding)
        double turnSpeedMean = 14.5;      // peak degrees/tick inside a flick
        double turnSpeedSpread = 6.2;
        double deadzoneYawDeg = 5.5;      // human angular slack before moving the mouse again
        double holdTicksMean = 7.0;       // ticks mouse rests almost still between flicks
        double yawJitter = 0.35;          // subtle drift during non-still ticks
        double pitchJitter = 0.25;
        double cruisePitch = 5.0;
        double cruisePitchSpread = 6.5;
        double overshootRate = 0.22;
        double overshootDeg = 4.2;
        double sprintJumpChance = 0.085;
        double avgJumpInterval = 21.0;
        double strafeWeaveRate = 0.16;
        double pauseChance = 0.015;
        double wTapChance = 0.018;        // brief sprint release while adjusting

        // Recorded real human pitch/yaw micro-snippets (small drift when walking straight)
        List<float[]> straightDrifts = new ArrayList<>(); // {dYaw, dPitch}
        // Recorded turn-burst profiles (first 2-3 ticks ratio & speed)
        List<float[]> turnBursts = new ArrayList<>();     // {absYaw, dPitch}
    }

    private static Profile profile = new Profile();
    private static boolean dirty;
    private static int ticks;

    private record MotionSample(Vec3d pos, float yawDeltaAbs, float yawDeltaSigned, float pitchDelta) {
    }

    private static final Deque<MotionSample> WINDOW = new ArrayDeque<>();
    private static Vec3d lastPos;
    private static float lastYaw;
    private static float lastPitch;
    private static boolean hadPrev;
    private static float prevYawSign;
    private static int ticksSinceJump;
    private static int stillRunTicks;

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
                    if (loaded.straightDrifts == null) loaded.straightDrifts = new ArrayList<>();
                    if (loaded.turnBursts == null) loaded.turnBursts = new ArrayList<>();
                    if (loaded.deadzoneYawDeg < 2.0) loaded.deadzoneYawDeg = 5.5;
                    if (loaded.holdTicksMean < 2.0) loaded.holdTicksMean = 7.0;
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

    /** ~2x longer learning curve (~4400 clean ticks for ~63%, ~10000+ for 90%+) for authentic capture. */
    static float quality() {
        double n = profile.acceptedSamples;
        if (n <= 0) return 0.0f;
        double score = 1.0 - Math.exp(-n / 4400.0);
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

    static float[] sampleStraightDrift() {
        if (profile.straightDrifts == null || profile.straightDrifts.isEmpty()) {
            return null;
        }
        return profile.straightDrifts.get(ThreadLocalRandom.current().nextInt(profile.straightDrifts.size()));
    }

    static void reset() {
        profile = new Profile();
        dirty = true;
        saveAsync();
    }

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

        // Ignore teleports / knockback spikes / extreme flicks
        if (horizSpeed > 2.5 || Math.abs(dy) > 2.5 || dYawAbs > 60.0f) {
            profile.filteredJunk++;
            WINDOW.clear();
            dirty = true;
            return;
        }

        // Standing still or micro-wiggling -> ignore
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

        // Filter spinning in place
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

        double alpha = profile.acceptedSamples < 300 ? 0.03 : 0.005;
        profile.acceptedSamples++;
        dirty = true;

        if (dYawAbs < 0.35f && Math.abs(dPitch) < 0.35f) {
            stillRunTicks++;
        } else {
            if (stillRunTicks >= 2 && stillRunTicks <= 40) {
                profile.holdTicksMean = lerp(profile.holdTicksMean, stillRunTicks, alpha * 2.0);
            }
            stillRunTicks = 0;
        }

        if (dYawAbs >= 2.0f && dYawAbs <= 45.0f) {
            profile.turnSpeedMean = lerp(profile.turnSpeedMean, dYawAbs, alpha);
            profile.turnSpeedSpread = lerp(profile.turnSpeedSpread,
                    Math.abs(dYawAbs - profile.turnSpeedMean), alpha);
            if (profile.turnBursts.size() < MAX_TURN_BURSTS) {
                profile.turnBursts.add(new float[]{dYawAbs, dPitch});
            } else if (ThreadLocalRandom.current().nextInt(6) == 0) {
                profile.turnBursts.set(ThreadLocalRandom.current().nextInt(MAX_TURN_BURSTS),
                        new float[]{dYawAbs, dPitch});
            }

            float sign = Math.signum(dYaw);
            if (prevYawSign != 0.0f && sign != prevYawSign && dYawAbs <= 14.0f) {
                profile.overshootRate = lerp(profile.overshootRate, 1.0, alpha * 2.0);
                profile.overshootDeg = lerp(profile.overshootDeg, dYawAbs, alpha * 2.0);
            } else {
                profile.overshootRate = lerp(profile.overshootRate, 0.0, alpha * 0.25);
            }
            prevYawSign = sign;
        } else if (dYawAbs < 2.0f) {
            profile.yawJitter = lerp(profile.yawJitter, dYawAbs, alpha);
            profile.pitchJitter = lerp(profile.pitchJitter, Math.min(3.5, Math.abs(dPitch)), alpha);
            profile.cruisePitch = lerp(profile.cruisePitch, MathHelper.clamp(pitch, -20.0, 28.0), alpha);
            profile.cruisePitchSpread = lerp(profile.cruisePitchSpread,
                    Math.abs(pitch - profile.cruisePitch), alpha);
            // Save real tiny straight-line drift pairs
            if (dYawAbs > 0.05f || Math.abs(dPitch) > 0.05f) {
                if (profile.straightDrifts.size() < MAX_STRAIGHT_SNIPPETS) {
                    profile.straightDrifts.add(new float[]{dYaw, dPitch});
                } else if (ThreadLocalRandom.current().nextInt(8) == 0) {
                    profile.straightDrifts.set(ThreadLocalRandom.current().nextInt(MAX_STRAIGHT_SNIPPETS),
                            new float[]{dYaw, dPitch});
                }
            }
        }

        if (player.isSprinting() && !player.isOnGround() && player.getVelocity().y > 0.2 && ticksSinceJump > 6) {
            profile.avgJumpInterval = lerp(profile.avgJumpInterval, Math.min(60, ticksSinceJump), alpha * 2.0);
            profile.sprintJumpChance = lerp(profile.sprintJumpChance, 1.0, alpha);
            ticksSinceJump = 0;
        } else if (player.isSprinting() && player.isOnGround()) {
            profile.sprintJumpChance = lerp(profile.sprintJumpChance, 0.0, alpha * 0.15);
        }

        boolean strafing = client.options.leftKey.isPressed() || client.options.rightKey.isPressed();
        if (client.options.forwardKey.isPressed()) {
            profile.strafeWeaveRate = lerp(profile.strafeWeaveRate, strafing ? 1.0 : 0.0, alpha * 0.5);
        }
    }

    private static double lerp(double current, double target, double alpha) {
        return current + (target - current) * alpha;
    }
}
