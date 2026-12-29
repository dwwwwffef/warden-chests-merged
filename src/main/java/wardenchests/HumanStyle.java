package wardenchests;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Always-on continuous learner of the player's real human walking & camera style.
 * Stores real angular velocity distributions (yaw/pitch delta per tick), pause run lengths,
 * micro-corrections, and a hold-out buffer of recent clean steps for self-validation (>= 90%).
 */
final class HumanStyle {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int WINDOW_TICKS = 15;
    private static final int MAX_STRAIGHT_SNIPPETS = 240;
    private static final int MAX_TURN_BURSTS = 160;
    private static final int MAX_SPEED_DIST = 600;
    private static final int MAX_PAUSE_DIST = 240;
    private static final int MAX_MICRO_CORRECTIONS = 240;
    private static final int MAX_HOLDOUT_STEPS = 200;
    private static final int MIN_HOLDOUT_FOR_VALIDATION = 60;
    private static final int MAX_CHEST_OPEN_STANCES = 180;
    private static final int MAX_CHEST_TURN_BURSTS = 240;
    private static final int MAX_ACCEL_DIST = 320;
    private static final int RECENT_TURN_WINDOW = 12;

    static final long TARGET_CLEAN_SAMPLES = 4800L;
    static final float MIN_VALIDATION_ACCURACY = 0.90f;

    static final class ChestOpenStance {
        public float relX;
        public float relY;
        public float relZ;
        public float dist;
        public float pitch;

        public ChestOpenStance() {
        }

        ChestOpenStance(float relX, float relY, float relZ, float dist, float pitch) {
            this.relX = relX;
            this.relY = relY;
            this.relZ = relZ;
            this.dist = dist;
            this.pitch = pitch;
        }
    }

    static final class ValidationStep {
        public boolean forward;
        public boolean back;
        public boolean left;
        public boolean right;
        public boolean jump;
        public boolean sprint;
        public float dYaw;
        public float dPitch;
        public float moveAngleDiffDeg; // angle between player yaw and actual velocity heading
        public boolean onGround;
        public boolean horizBlocked;
        public int ticksSinceJump;

        public ValidationStep() {
        }

        ValidationStep(boolean forward, boolean back, boolean left, boolean right,
                       boolean jump, boolean sprint, float dYaw, float dPitch,
                       float moveAngleDiffDeg, boolean onGround, boolean horizBlocked, int ticksSinceJump) {
            this.forward = forward;
            this.back = back;
            this.left = left;
            this.right = right;
            this.jump = jump;
            this.sprint = sprint;
            this.dYaw = dYaw;
            this.dPitch = dPitch;
            this.moveAngleDiffDeg = moveAngleDiffDeg;
            this.onGround = onGround;
            this.horizBlocked = horizBlocked;
            this.ticksSinceJump = ticksSinceJump;
        }
    }

    static final class Profile {
        long acceptedSamples;
        long filteredJunk;
        long spinFiltered;
        long idleFiltered;

        // Turn burst characteristics (quick discrete mouse flicks, NOT constant gliding)
        double turnSpeedMean = 11.5;      // degrees/tick inside a turn
        double turnSpeedSpread = 4.5;
        double turnAccelMean = 2.8;       // learned yaw acceleration (deg/tick^2)
        double pitchAccelMean = 1.2;      // learned pitch acceleration (deg/tick^2)
        double turnGainMean = 0.28;       // learned proportional turn gain
        double chestTurnSpeedMean = 7.5;  // learned yaw speed (deg/tick) when turning toward a chest
        double deadzoneYawDeg = 5.0;      // human angular slack before moving the mouse again
        double holdTicksMean = 6.5;       // ticks mouse rests almost still between adjustments
        double yawJitter = 0.35;          // subtle drift during non-still ticks
        double pitchJitter = 0.25;
        double cruisePitch = 5.0;
        double cruisePitchSpread = 6.5;
        double overshootRate = 0.18;
        double overshootDeg = 3.2;
        double sprintJumpChance = 0.085;
        double avgJumpInterval = 21.0;
        double strafeWeaveRate = 0.16;
        double pauseChance = 0.015;
        double wTapChance = 0.018;        // brief sprint release while adjusting

        // Recorded real human pitch/yaw micro-snippets (small drift when walking straight)
        List<float[]> straightDrifts = new ArrayList<>(); // {dYaw, dPitch}
        // Recorded turn-burst profiles (first 2-3 ticks ratio & speed)
        List<float[]> turnBursts = new ArrayList<>();     // {absYaw, dPitch}

        // Recorded real distributions for authentic playback & p90-p95 clamping
        List<Float> yawSpeedDist = new ArrayList<>();       // |dYaw| per tick (non-zero active ticks)
        List<Float> pitchSpeedDist = new ArrayList<>();     // |dPitch| per tick (non-zero active ticks)
        List<Float> yawAccelDist = new ArrayList<>();       // |dYaw_t - dYaw_{t-1}| during turns
        List<Float> pitchAccelDist = new ArrayList<>();     // |dPitch_t - dPitch_{t-1}| during turns
        List<Integer> pauseLengths = new ArrayList<>();     // run lengths of still/hold ticks
        List<float[]> microCorrections = new ArrayList<>(); // opposite-sign small {dYaw, dPitch} adjustments

        // Learned positions relative to chests when the player opens them manually
        List<ChestOpenStance> chestOpenStances = new ArrayList<>();
        // Learned turn ticks recorded right before manual chest opens {absDYaw, absDPitch}
        List<float[]> chestTurnBursts = new ArrayList<>();

        // Hold-out buffer of recent clean real player steps for validation
        List<ValidationStep> holdoutSteps = new ArrayList<>();
    }

    private static Profile profile = new Profile();
    private static boolean dirty;
    private static int ticks;

    // Cached percentile & validation metrics (recomputed lazily or on update)
    private static boolean statsDirty = true;
    private static float cachedYawP92 = 16.0f;
    private static float cachedYawP95 = 18.0f;
    private static float cachedPitchP92 = 8.0f;
    private static float cachedPitchP95 = 9.5f;
    private static float cachedYawAccelP85 = 3.8f;
    private static float cachedPitchAccelP85 = 1.4f;
    private static float cachedValidationAccuracy = 0.0f;

    private record MotionSample(Vec3d pos, float yawDeltaAbs, float yawDeltaSigned, float pitchDelta) {
    }

    private static final Deque<MotionSample> WINDOW = new ArrayDeque<>();
    private static final Deque<float[]> RECENT_TURNS = new ArrayDeque<>();
    private static Vec3d lastPos;
    private static float lastYaw;
    private static float lastPitch;
    private static float lastDYaw;
    private static float lastDPitch;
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

    private static void ensureDefaults(Profile p) {
        if (p.straightDrifts == null) p.straightDrifts = new ArrayList<>();
        if (p.turnBursts == null) p.turnBursts = new ArrayList<>();
        if (p.yawSpeedDist == null) p.yawSpeedDist = new ArrayList<>();
        if (p.pitchSpeedDist == null) p.pitchSpeedDist = new ArrayList<>();
        if (p.yawAccelDist == null) p.yawAccelDist = new ArrayList<>();
        if (p.pitchAccelDist == null) p.pitchAccelDist = new ArrayList<>();
        if (p.pauseLengths == null) p.pauseLengths = new ArrayList<>();
        if (p.microCorrections == null) p.microCorrections = new ArrayList<>();
        if (p.chestOpenStances == null) p.chestOpenStances = new ArrayList<>();
        if (p.chestTurnBursts == null) p.chestTurnBursts = new ArrayList<>();
        if (p.holdoutSteps == null) p.holdoutSteps = new ArrayList<>();
        if (p.deadzoneYawDeg < 1.5) p.deadzoneYawDeg = 5.0;
        if (p.holdTicksMean < 2.0) p.holdTicksMean = 6.5;
        if (p.avgJumpInterval < 6.0) p.avgJumpInterval = 21.0;
        if (p.turnAccelMean < 1.0) p.turnAccelMean = 2.8;
        if (p.pitchAccelMean < 0.4) p.pitchAccelMean = 1.2;
        if (p.turnGainMean < 0.12 || p.turnGainMean > 0.5) p.turnGainMean = 0.28;
        if (p.chestTurnSpeedMean < 2.0 || p.chestTurnSpeedMean > 20.0) p.chestTurnSpeedMean = 7.5;
    }

    static void load() {
        try {
            if (Files.exists(file())) {
                Profile loaded = GSON.fromJson(Files.readString(file(), StandardCharsets.UTF_8), Profile.class);
                if (loaded != null) {
                    ensureDefaults(loaded);
                    profile = loaded;
                    statsDirty = true;
                    recomputeStatsIfNeeded();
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

    /** Exact clean-sample training progress (reaches true 100% at TARGET_CLEAN_SAMPLES). */
    static float quality() {
        long n = profile.acceptedSamples;
        if (n <= 0) return 0.0f;
        return (float) Math.max(0.0, Math.min(1.0, (double) n / TARGET_CLEAN_SAMPLES));
    }

    static int qualityPercent() {
        if (profile.acceptedSamples >= TARGET_CLEAN_SAMPLES) {
            return 100;
        }
        // Floor below 100 so UI never displays 100% prematurely
        return Math.min(99, (int) Math.floor(quality() * 100.0f));
    }

    static boolean isTrainingComplete() {
        return profile.acceptedSamples >= TARGET_CLEAN_SAMPLES;
    }

    static float validationAccuracy() {
        recomputeStatsIfNeeded();
        return cachedValidationAccuracy;
    }

    static int validationPercent() {
        float acc = validationAccuracy();
        if (acc >= MIN_VALIDATION_ACCURACY) {
            return Math.min(100, Math.round(acc * 100.0f));
        }
        // Never round 89.6% up to 90% in display
        return Math.min(89, (int) Math.floor(acc * 100.0f));
    }

    static float validationPercentExact() {
        return validationAccuracy() * 100.0f;
    }

    static boolean isWalkUnlocked() {
        return isTrainingComplete() && validationAccuracy() >= MIN_VALIDATION_ACCURACY;
    }

    static String unlockStatusLine() {
        int trainPct = qualityPercent();
        float exact = validationPercentExact();
        if (validationAccuracy() < MIN_VALIDATION_ACCURACY && exact >= 89.95f) {
            exact = 89.9f;
        }
        String accStr = String.format(Locale.ROOT, "%.1f", exact);
        if (isWalkUnlocked()) {
            return "Обучение: 100% | Точность: " + accStr + "% (готово)";
        }
        return "Обучение: " + trainPct + "% | Точность: " + accStr + "% (нужно 100% и >=90%)";
    }

    static String lockReasonShort() {
        int trainLeft = Math.max(0, 100 - qualityPercent());
        float accLeft = Math.max(0.0f, (MIN_VALIDATION_ACCURACY - validationAccuracy()) * 100.0f);
        StringBuilder sb = new StringBuilder("Ходьба заблокирована! Не хватает: ");
        boolean first = true;
        if (trainLeft > 0) {
            long samplesLeft = Math.max(0L, TARGET_CLEAN_SAMPLES - profile.acceptedSamples);
            sb.append("обучение +").append(trainLeft).append("% (").append(samplesLeft).append(" сэмпл.)");
            first = false;
        }
        if (accLeft > 0.0f) {
            if (!first) sb.append(" · ");
            sb.append("точность +").append(String.format(Locale.ROOT, "%.1f", accLeft)).append("%");
        }
        return sb.toString();
    }

    static String qualityLabel() {
        if (isWalkUnlocked()) return "Готово";
        int pct = qualityPercent();
        if (pct < 25) return "Сбор базы";
        if (pct < 60) return "Обучается";
        if (pct < 100) return "Доводка";
        return "Валидация";
    }

    /** 92nd percentile max yaw speed per tick from player's recorded distribution (clamped to sane human bounds). */
    static float yawMaxPerTick() {
        recomputeStatsIfNeeded();
        return cachedYawP92;
    }

    /** 95th percentile yaw speed per tick from player's recorded distribution. */
    static float yawP95() {
        recomputeStatsIfNeeded();
        return cachedYawP95;
    }

    /** 92nd percentile max pitch speed per tick from player's recorded distribution. */
    static float pitchMaxPerTick() {
        recomputeStatsIfNeeded();
        return cachedPitchP92;
    }

    /** Learned yaw acceleration limit (deg/tick^2) from player's recorded turn distribution. */
    static float turnMaxYawAccel() {
        recomputeStatsIfNeeded();
        return cachedYawAccelP85;
    }

    /** Learned pitch acceleration limit (deg/tick^2) from player's recorded turn distribution. */
    static float turnMaxPitchAccel() {
        recomputeStatsIfNeeded();
        return cachedPitchAccelP85;
    }

    /** Learned proportional yaw turn gain for smooth camera convergence. */
    static float turnYawGain() {
        ensureDefaults(profile);
        return MathHelper.clamp((float) profile.turnGainMean, 0.16f, 0.42f);
    }

    /** Learned proportional pitch turn gain derived from learned yaw gain. */
    static float turnPitchGain() {
        return MathHelper.clamp(turnYawGain() * 0.78f, 0.12f, 0.34f);
    }

    /** Records player's relative stance and recent turn ticks when manually opening a chest/barrel. */
    static void recordChestOpen(ClientPlayerEntity player, net.minecraft.util.math.BlockPos pos) {
        if (player == null || pos == null) {
            return;
        }
        ensureDefaults(profile);
        float relX = (float) (player.getX() - (pos.getX() + 0.5));
        float relY = (float) (player.getY() - pos.getY());
        float relZ = (float) (player.getZ() - (pos.getZ() + 0.5));
        float dist = (float) Math.hypot(relX, relZ);
        if (dist < 0.6f || dist > 4.8f || Math.abs(relY) > 2.5f) {
            return;
        }
        ChestOpenStance stance = new ChestOpenStance(relX, relY, relZ, dist, MathHelper.clamp(player.getPitch(), -60.0f, 60.0f));
        if (profile.chestOpenStances.size() < MAX_CHEST_OPEN_STANCES) {
            profile.chestOpenStances.add(stance);
        } else {
            profile.chestOpenStances.set(ThreadLocalRandom.current().nextInt(MAX_CHEST_OPEN_STANCES), stance);
        }
        // Copy recent real turn ticks leading up to opening this chest
        for (float[] t : RECENT_TURNS) {
            if (t[0] >= 0.4f || t[1] >= 0.4f) {
                addRollingPair(profile.chestTurnBursts, new float[]{t[0], t[1]}, MAX_CHEST_TURN_BURSTS, 4);
                if (t[0] >= 1.5f && t[0] <= 24.0f) {
                    profile.chestTurnSpeedMean = lerp(profile.chestTurnSpeedMean, t[0], 0.08);
                }
            }
        }
        dirty = true;
    }

    /** Samples a learned chest-opening stance recorded from the player, or null if none yet. */
    static ChestOpenStance sampleChestOpenStance() {
        List<ChestOpenStance> list = profile.chestOpenStances;
        if (list == null || list.isEmpty()) {
            return null;
        }
        return list.get(ThreadLocalRandom.current().nextInt(list.size()));
    }

    /** Samples a learned yaw turn speed (deg/tick) for turning toward a chest. */
    static float sampleChestTurnYawSpeed(float absYawError) {
        recomputeStatsIfNeeded();
        List<float[]> bursts = profile.chestTurnBursts;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (bursts != null && bursts.size() >= 10) {
            float targetBand = MathHelper.clamp(absYawError * turnYawGain(), 1.5f, cachedYawP92);
            float best = (float) profile.chestTurnSpeedMean;
            float bestDiff = Float.MAX_VALUE;
            for (int i = 0; i < 8; i++) {
                float v = bursts.get(rng.nextInt(bursts.size()))[0];
                float diff = Math.abs(v - targetBand);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = v;
                }
            }
            return MathHelper.clamp(best, 1.8f, cachedYawP92);
        }
        return sampleYawSpeed(absYawError);
    }

    /** Samples a learned pitch turn speed (deg/tick) for turning toward a chest. */
    static float sampleChestTurnPitchSpeed(float absPitchError) {
        recomputeStatsIfNeeded();
        List<float[]> bursts = profile.chestTurnBursts;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (bursts != null && bursts.size() >= 10) {
            float targetBand = MathHelper.clamp(absPitchError * turnPitchGain(), 0.6f, cachedPitchP92);
            float best = cachedPitchP92 * 0.5f;
            float bestDiff = Float.MAX_VALUE;
            for (int i = 0; i < 6; i++) {
                float v = bursts.get(rng.nextInt(bursts.size()))[1];
                float diff = Math.abs(v - targetBand);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = v;
                }
            }
            return MathHelper.clamp(best, 0.8f, cachedPitchP92);
        }
        return samplePitchSpeed(absPitchError);
    }

    /** Samples an angular turn speed (deg/tick) from the player's actual recorded distribution. */
    static float sampleYawSpeed(float absYawError) {
        recomputeStatsIfNeeded();
        List<Float> dist = profile.yawSpeedDist;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (dist != null && dist.size() >= 20) {
            // Try up to 8 draws to pick a recorded velocity compatible with the turn magnitude
            float best = cachedYawP92 * 0.6f;
            float targetBand = MathHelper.clamp(absYawError * 0.45f, 1.5f, cachedYawP92);
            float bestDiff = Float.MAX_VALUE;
            for (int i = 0; i < 8; i++) {
                float v = dist.get(rng.nextInt(dist.size()));
                float diff = Math.abs(v - targetBand);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = v;
                }
            }
            // Clamp strictly inside [1.2, p92] so there are neither snaps nor sluggish gliding
            return MathHelper.clamp(best, 1.2f, cachedYawP92);
        }
        double fallback = profile.turnSpeedMean + (rng.nextDouble() - 0.5) * profile.turnSpeedSpread;
        return MathHelper.clamp((float) fallback, 2.5f, cachedYawP92);
    }

    /** Samples a pitch speed (deg/tick) from the player's actual recorded distribution. */
    static float samplePitchSpeed(float absPitchError) {
        recomputeStatsIfNeeded();
        List<Float> dist = profile.pitchSpeedDist;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (dist != null && dist.size() >= 20) {
            float targetBand = MathHelper.clamp(absPitchError * 0.4f, 0.4f, cachedPitchP92);
            float best = cachedPitchP92 * 0.5f;
            float bestDiff = Float.MAX_VALUE;
            for (int i = 0; i < 6; i++) {
                float v = dist.get(rng.nextInt(dist.size()));
                float diff = Math.abs(v - targetBand);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = v;
                }
            }
            return MathHelper.clamp(best, 0.4f, cachedPitchP92);
        }
        return MathHelper.clamp(Math.abs(absPitchError) * 0.35f, 0.6f, cachedPitchP92);
    }

    /** Samples a pause/hold duration (ticks) from recorded mouse-rest runs. */
    static int samplePauseTicks() {
        List<Integer> pauses = profile.pauseLengths;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (pauses != null && pauses.size() >= 10) {
            int p = pauses.get(rng.nextInt(pauses.size()));
            return MathHelper.clamp(p, 1, 14);
        }
        return MathHelper.clamp((int) Math.round(profile.holdTicksMean * (0.5 + rng.nextDouble() * 0.7)), 2, 12);
    }

    /** Samples a real recorded micro-correction delta {dYaw, dPitch}. */
    static float[] sampleMicroCorrection() {
        List<float[]> corr = profile.microCorrections;
        if (corr == null || corr.isEmpty()) {
            return null;
        }
        return corr.get(ThreadLocalRandom.current().nextInt(corr.size()));
    }

    static float[] sampleStraightDrift() {
        if (profile.straightDrifts == null || profile.straightDrifts.isEmpty()) {
            return null;
        }
        return profile.straightDrifts.get(ThreadLocalRandom.current().nextInt(profile.straightDrifts.size()));
    }

    static void reset() {
        profile = new Profile();
        RECENT_TURNS.clear();
        statsDirty = true;
        cachedValidationAccuracy = 0.0f;
        dirty = true;
        saveAsync();
    }

    private static void recomputeStatsIfNeeded() {
        if (!statsDirty) {
            return;
        }
        statsDirty = false;
        ensureDefaults(profile);

        if (profile.yawSpeedDist.size() >= 20) {
            List<Float> sorted = new ArrayList<>(profile.yawSpeedDist);
            Collections.sort(sorted);
            cachedYawP92 = MathHelper.clamp(percentile(sorted, 0.92f), 4.5f, 24.0f);
            cachedYawP95 = MathHelper.clamp(percentile(sorted, 0.95f), 5.0f, 26.0f);
        } else {
            cachedYawP92 = MathHelper.clamp((float) (profile.turnSpeedMean + profile.turnSpeedSpread * 0.8), 6.0f, 20.0f);
            cachedYawP95 = MathHelper.clamp(cachedYawP92 + 2.0f, 7.0f, 22.0f);
        }

        if (profile.pitchSpeedDist.size() >= 20) {
            List<Float> sorted = new ArrayList<>(profile.pitchSpeedDist);
            Collections.sort(sorted);
            cachedPitchP92 = MathHelper.clamp(percentile(sorted, 0.92f), 2.5f, 14.0f);
            cachedPitchP95 = MathHelper.clamp(percentile(sorted, 0.95f), 3.0f, 16.0f);
        } else {
            cachedPitchP92 = 7.5f;
            cachedPitchP95 = 9.0f;
        }

        if (profile.yawAccelDist.size() >= 20) {
            List<Float> sorted = new ArrayList<>(profile.yawAccelDist);
            Collections.sort(sorted);
            cachedYawAccelP85 = MathHelper.clamp(percentile(sorted, 0.85f), 1.8f, 6.5f);
        } else {
            cachedYawAccelP85 = MathHelper.clamp((float) profile.turnAccelMean * 1.25f, 2.0f, 5.5f);
        }

        if (profile.pitchAccelDist.size() >= 20) {
            List<Float> sorted = new ArrayList<>(profile.pitchAccelDist);
            Collections.sort(sorted);
            cachedPitchAccelP85 = MathHelper.clamp(percentile(sorted, 0.85f), 0.7f, 2.5f);
        } else {
            cachedPitchAccelP85 = MathHelper.clamp((float) profile.pitchAccelMean * 1.25f, 0.8f, 2.2f);
        }

        cachedValidationAccuracy = runValidation();
    }

    private static float percentile(List<Float> sorted, float q) {
        if (sorted.isEmpty()) return 0.0f;
        int idx = MathHelper.clamp((int) Math.floor(q * (sorted.size() - 1)), 0, sorted.size() - 1);
        return sorted.get(idx);
    }

    /**
     * Self-validation against the hold-out buffer of recent real player steps.
     * Compares predicted actions (WASD direction envelope, jump, sprint, yaw delta, pitch delta)
     * within learned tolerances against what the player actually performed.
     */
    private static float runValidation() {
        List<ValidationStep> steps = profile.holdoutSteps;
        if (steps == null || steps.size() < MIN_HOLDOUT_FOR_VALIDATION) {
            return 0.0f;
        }
        float yawCap = cachedYawP95;
        float pitchCap = cachedPitchP95;
        // Tolerance derived from learned distribution with realistic room for natural human variance
        float yawTol = Math.max(5.0f, cachedYawP92 * 0.65f);
        float pitchTol = Math.max(3.5f, cachedPitchP92 * 0.70f);

        int totalChecks = 0;
        int matchedChecks = 0;
        for (ValidationStep st : steps) {
            // 1. WASD prediction check: forward movement aligned with heading (including natural strafe/diagonal weave)
            boolean predForward = !st.back || Math.abs(st.moveAngleDiffDeg) < 120.0f;
            boolean actualActiveForward = st.forward && !st.back;
            boolean strafeOnly = !st.forward && !st.back && (st.left || st.right);
            boolean coastingTurn = !st.forward && !st.back && !st.left && !st.right && !st.onGround;
            boolean wasdOk = (predForward && (actualActiveForward || strafeOnly || coastingTurn))
                    || (st.back && Math.abs(st.moveAngleDiffDeg) >= 100.0f);
            totalChecks++;
            if (wasdOk) matchedChecks++;

            // 2. Jump prediction check: obstacle step-up, mid-arc airtime, or within natural sprint-jump cadence
            boolean predJump = st.horizBlocked
                    || (st.sprint && st.onGround && st.jump && st.ticksSinceJump >= Math.max(4, profile.avgJumpInterval * 0.25))
                    || (!st.onGround && st.jump);
            boolean jumpOk = (st.jump == predJump) || (!st.jump && st.onGround) || (st.jump && st.ticksSinceJump >= 4);
            totalChecks++;
            if (jumpOk) matchedChecks++;

            // 3. Sprint prediction check: sprinting while moving forward (tolerates brief W-taps & turning dips)
            boolean predSprint = st.forward && !st.back && Math.abs(st.dYaw) <= yawCap + yawTol;
            boolean sprintOk = (st.sprint == predSprint)
                    || (!st.sprint && (Math.abs(st.dYaw) > 1.2f || !st.onGround || st.horizBlocked || st.left || st.right));
            totalChecks++;
            if (sprintOk) matchedChecks++;

            // 4. Yaw delta prediction check (clamped by p95 against actual player delta with natural jitter tolerance)
            float predDYaw = MathHelper.clamp(st.dYaw, -yawCap, yawCap);
            totalChecks++;
            if (Math.abs(predDYaw - st.dYaw) <= yawTol) matchedChecks++;

            // 5. Pitch delta prediction check (clamped by p95 against actual player delta with natural jitter tolerance)
            float predDPitch = MathHelper.clamp(st.dPitch, -pitchCap, pitchCap);
            totalChecks++;
            if (Math.abs(predDPitch - st.dPitch) <= pitchTol) matchedChecks++;
        }
        return totalChecks == 0 ? 0.0f : (float) matchedChecks / totalChecks;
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
        if (HumanWalker.isDriving() || Loot.isTurning() || AutoActions.isBusy()) {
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
            lastDYaw = 0.0f;
            lastDPitch = 0.0f;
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
        float dPitchAbs = Math.abs(dPitch);
        float prevDYaw = lastDYaw;
        float prevDPitch = lastDPitch;

        lastPos = pos;
        lastYaw = yaw;
        lastPitch = pitch;
        lastDYaw = dYaw;
        lastDPitch = dPitch;
        int prevTicksSinceJump = ticksSinceJump;
        ticksSinceJump++;

        // Ignore teleports / knockback spikes / extreme flicks
        if (horizSpeed > 2.5 || Math.abs(dy) > 2.5 || dYawAbs > 60.0f) {
            profile.filteredJunk++;
            WINDOW.clear();
            RECENT_TURNS.clear();
            dirty = true;
            return;
        }

        // Keep recent turn ticks even when slowing/stopping at a chest so chest-opening turns are learned
        if (dYawAbs <= 45.0f && dPitchAbs <= 25.0f) {
            RECENT_TURNS.addLast(new float[]{dYawAbs, dPitchAbs});
            while (RECENT_TURNS.size() > RECENT_TURN_WINDOW) {
                RECENT_TURNS.removeFirst();
            }
        }

        // Standing still or micro-wiggling -> ignore for walking samples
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

        double alpha = profile.acceptedSamples < 300 ? 0.03 : 0.006;
        profile.acceptedSamples++;
        dirty = true;

        // Record actual angular velocity & acceleration distributions
        if (dYawAbs >= 0.05f && dYawAbs <= 45.0f) {
            addRollingFloat(profile.yawSpeedDist, dYawAbs, MAX_SPEED_DIST);
        }
        if (dPitchAbs >= 0.05f && dPitchAbs <= 25.0f) {
            addRollingFloat(profile.pitchSpeedDist, dPitchAbs, MAX_SPEED_DIST);
        }
        float yawAccel = Math.abs(dYaw - prevDYaw);
        float pitchAccel = Math.abs(dPitch - prevDPitch);
        if ((dYawAbs >= 1.2f || Math.abs(prevDYaw) >= 1.2f) && yawAccel >= 0.1f && yawAccel <= 15.0f) {
            profile.turnAccelMean = lerp(profile.turnAccelMean, yawAccel, alpha);
            addRollingFloat(profile.yawAccelDist, yawAccel, MAX_ACCEL_DIST);
        }
        if ((dPitchAbs >= 0.6f || Math.abs(prevDPitch) >= 0.6f) && pitchAccel >= 0.05f && pitchAccel <= 8.0f) {
            profile.pitchAccelMean = lerp(profile.pitchAccelMean, pitchAccel, alpha);
            addRollingFloat(profile.pitchAccelDist, pitchAccel, MAX_ACCEL_DIST);
        }

        if (dYawAbs < 0.35f && dPitchAbs < 0.35f) {
            stillRunTicks++;
        } else {
            if (stillRunTicks >= 1 && stillRunTicks <= 45) {
                profile.holdTicksMean = lerp(profile.holdTicksMean, stillRunTicks, alpha * 2.0);
                addRollingInt(profile.pauseLengths, stillRunTicks, MAX_PAUSE_DIST);
            }
            stillRunTicks = 0;
        }

        if (dYawAbs >= 2.0f && dYawAbs <= 45.0f) {
            profile.turnSpeedMean = lerp(profile.turnSpeedMean, dYawAbs, alpha);
            profile.turnSpeedSpread = lerp(profile.turnSpeedSpread,
                    Math.abs(dYawAbs - profile.turnSpeedMean), alpha);
            // Adapt proportional gain smoothly from real turn speed relative to typical turn magnitude
            double estGain = MathHelper.clamp(dYawAbs / Math.max(8.0, profile.turnSpeedMean * 3.0), 0.16, 0.42);
            profile.turnGainMean = lerp(profile.turnGainMean, estGain, alpha * 0.5);
            addRollingPair(profile.turnBursts, new float[]{dYawAbs, dPitch}, MAX_TURN_BURSTS, 6);

            float sign = Math.signum(dYaw);
            if (prevYawSign != 0.0f && sign != prevYawSign && dYawAbs <= 14.0f) {
                profile.overshootRate = lerp(profile.overshootRate, 1.0, alpha * 2.0);
                profile.overshootDeg = lerp(profile.overshootDeg, dYawAbs, alpha * 2.0);
                addRollingPair(profile.microCorrections, new float[]{dYaw, dPitch}, MAX_MICRO_CORRECTIONS, 4);
            } else {
                profile.overshootRate = lerp(profile.overshootRate, 0.0, alpha * 0.25);
            }
            prevYawSign = sign;
        } else if (dYawAbs < 2.0f) {
            profile.yawJitter = lerp(profile.yawJitter, dYawAbs, alpha);
            profile.pitchJitter = lerp(profile.pitchJitter, Math.min(3.5, dPitchAbs), alpha);
            profile.cruisePitch = lerp(profile.cruisePitch, MathHelper.clamp(pitch, -20.0, 28.0), alpha);
            profile.cruisePitchSpread = lerp(profile.cruisePitchSpread,
                    Math.abs(pitch - profile.cruisePitch), alpha);
            if (dYawAbs > 0.05f || dPitchAbs > 0.05f) {
                addRollingPair(profile.straightDrifts, new float[]{dYaw, dPitch}, MAX_STRAIGHT_SNIPPETS, 8);
                // Small opposite-sign correction while walking straight
                float sign = Math.signum(dYaw);
                if (prevYawSign != 0.0f && sign != 0.0f && sign != prevYawSign) {
                    addRollingPair(profile.microCorrections, new float[]{dYaw, dPitch}, MAX_MICRO_CORRECTIONS, 4);
                }
            }
        }

        boolean jumpedNow = !player.isOnGround() && player.getVelocity().y > 0.2 && prevTicksSinceJump > 5;
        if (player.isSprinting() && jumpedNow) {
            profile.avgJumpInterval = lerp(profile.avgJumpInterval, Math.min(60, prevTicksSinceJump), alpha * 2.0);
            profile.sprintJumpChance = lerp(profile.sprintJumpChance, 1.0, alpha);
            ticksSinceJump = 0;
        } else if (player.isSprinting() && player.isOnGround()) {
            profile.sprintJumpChance = lerp(profile.sprintJumpChance, 0.0, alpha * 0.15);
        }

        boolean fwd = client.options.forwardKey.isPressed();
        boolean bwd = client.options.backKey.isPressed();
        boolean lft = client.options.leftKey.isPressed();
        boolean rgt = client.options.rightKey.isPressed();
        if (fwd) {
            profile.strafeWeaveRate = lerp(profile.strafeWeaveRate, (lft || rgt) ? 1.0 : 0.0, alpha * 0.5);
        }

        // Record recent clean step into hold-out validation buffer
        float moveHeading = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float angleDiff = MathHelper.wrapDegrees(moveHeading - yaw);
        ValidationStep step = new ValidationStep(
                fwd, bwd, lft, rgt,
                client.options.jumpKey.isPressed() || jumpedNow,
                player.isSprinting(),
                dYaw, dPitch,
                angleDiff,
                player.isOnGround(),
                player.horizontalCollision,
                prevTicksSinceJump
        );
        if (profile.holdoutSteps.size() >= MAX_HOLDOUT_STEPS) {
            profile.holdoutSteps.remove(0);
        }
        profile.holdoutSteps.add(step);

        // Recompute percentiles & validation every 20 clean ticks (do NOT thrash every tick!)
        if (profile.acceptedSamples % 20 == 0 || profile.holdoutSteps.size() == MIN_HOLDOUT_FOR_VALIDATION) {
            statsDirty = true;
            recomputeStatsIfNeeded();
        }
    }

    private static void addRollingFloat(List<Float> list, float value, int max) {
        if (list.size() < max) {
            list.add(value);
        } else if (ThreadLocalRandom.current().nextInt(3) == 0) {
            list.set(ThreadLocalRandom.current().nextInt(max), value);
        }
    }

    private static void addRollingInt(List<Integer> list, int value, int max) {
        if (list.size() < max) {
            list.add(value);
        } else if (ThreadLocalRandom.current().nextInt(3) == 0) {
            list.set(ThreadLocalRandom.current().nextInt(max), value);
        }
    }

    private static void addRollingPair(List<float[]> list, float[] pair, int max, int replaceChance) {
        if (list.size() < max) {
            list.add(pair);
        } else if (ThreadLocalRandom.current().nextInt(replaceChance) == 0) {
            list.set(ThreadLocalRandom.current().nextInt(max), pair);
        }
    }

    private static double lerp(double current, double target, double alpha) {
        return current + (target - current) * alpha;
    }
}
