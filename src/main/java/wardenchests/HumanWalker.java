package wardenchests;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Bursty, saccadic human walking & camera imitation engine.
 * Replaces robotic smooth sinusoids with:
 *  - Discrete quick flick bursts + mouse-rest hold intervals (deadzone)
 *  - Real Minecraft mouse GCD quantization (matches player's mouse sensitivity)
 *  - Replay of captured real micro-drifts from HumanStyle
 *  - Imperfect W-tap / strafe corrections / uneven sprint-jump cadence / quick glances
 */
final class HumanWalker {
    private static boolean driving;
    private static int yieldTicks;
    private static int pauseTicks;
    private static int wTapTicks;
    private static int strafeTicks;
    private static int strafeDir;
    private static int jumpCooldown;

    // Saccade / burst state for camera (no continuous robotic tracking!)
    private static int flickTicksLeft;
    private static float flickStepYaw;
    private static float flickStepPitch;
    private static int restTicksLeft;
    private static float glanceOffsetYaw;
    private static int glanceTicksLeft;

    private HumanWalker() {
    }

    static boolean isDriving() {
        return driving;
    }

    static void setEnabled(MinecraftClient client, boolean enabled) {
        ChestConfig.get().autoWalk = enabled;
        ChestConfig.save();
        if (!enabled) {
            releaseAll(client);
            driving = false;
        }
    }

    static void tickCityRoute(MinecraftClient client) {
        ChestConfig cfg = ChestConfig.get();
        if (!cfg.autoWalk || !cfg.warden || !cfg.route || AutoActions.isWalkingBase()) {
            if (!AutoActions.isWalkingBase()) {
                stop(client);
            }
            return;
        }
        ClientPlayerEntity player = client.player;
        if (player == null || !player.isAlive() || client.currentScreen != null) {
            stop(client);
            return;
        }
        String world = ChestTracker.worldKey(client);
        if (world.endsWith("#?") || !ChestTracker.nearCity(client)) {
            stop(client);
            return;
        }
        List<Route.Target> route = Route.current(world);
        if (route.isEmpty()) {
            stop(client);
            return;
        }
        Route.Target next = route.get(0);
        BlockPos goal = next.pos();
        List<BlockPos> path = PathFinder.path(goal);
        if (path.isEmpty()) {
            stop(client);
            return;
        }
        double dist = player.getEyePos().distanceTo(next.centre());
        if (dist <= 3.0) {
            releaseMoveKeys(client);
            driving = true;
            lookHuman(client, player, next.centre(), false);
            return;
        }
        walkAlongPath(client, path, true);
    }

    static boolean walkToBaseChest(MinecraftClient client, BlockPos target) {
        ClientPlayerEntity player = client.player;
        if (player == null || !player.isAlive()) {
            return false;
        }
        if (!ChestConfig.get().autoWalk) {
            stop(client);
            return false;
        }
        Vec3d center = Vec3d.ofCenter(target);
        if (player.squaredDistanceTo(center) <= 9.0) {
            stop(client);
            lookHuman(client, player, center, false);
            return true;
        }
        List<BlockPos> path = PathFinder.path(target);
        if (!path.isEmpty()) {
            walkAlongPath(client, path, false);
        } else {
            driveTowards(client, center, false, false);
        }
        return false;
    }

    private static void walkAlongPath(MinecraftClient client, List<BlockPos> path, boolean allowSprint) {
        ClientPlayerEntity player = client.player;
        int nearest = 0;
        double bestSq = Double.MAX_VALUE;
        BlockPos me = player.getBlockPos();
        for (int i = 0; i < path.size(); i++) {
            double d = path.get(i).getSquaredDistance(me);
            if (d < bestSq) {
                bestSq = d;
                nearest = i;
            }
        }
        int lookAhead = allowSprint ? 3 + (Math.abs(me.getX() + me.getZ()) % 2) : 2;
        int lookIdx = Math.min(path.size() - 1, nearest + lookAhead);
        BlockPos lookPos = path.get(lookIdx);
        Vec3d targetVec = new Vec3d(lookPos.getX() + 0.5, lookPos.getY() + 0.15, lookPos.getZ() + 0.5);

        boolean trailJump = nearest + 1 < path.size() && Trails.isJump(path.get(nearest), path.get(nearest + 1));
        boolean stepUp = lookPos.getY() > me.getY() || player.horizontalCollision;
        driveTowards(client, targetVec, allowSprint && bestSq > 1.5, trailJump || stepUp);
    }

    private static void driveTowards(MinecraftClient client, Vec3d targetVec, boolean wantSprint, boolean needJump) {
        ClientPlayerEntity player = client.player;
        HumanStyle.Profile s = HumanStyle.get();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        if (yieldTicks > 0) {
            yieldTicks--;
            driving = false;
            return;
        }
        if (client.options.backKey.isPressed() && !driving) {
            yieldTicks = 12;
            return;
        }

        driving = true;
        if (jumpCooldown > 0) jumpCooldown--;

        // Brief human hesitation / micro-pause
        if (pauseTicks > 0) {
            pauseTicks--;
            client.options.forwardKey.setPressed(false);
            client.options.sprintKey.setPressed(false);
            return;
        }
        if (wantSprint && rng.nextDouble() < s.pauseChance * 0.18) {
            pauseTicks = 2 + rng.nextInt(5);
            return;
        }

        // Occasional W-tap / brief sprint release (very human!)
        if (wTapTicks > 0) {
            wTapTicks--;
            client.options.sprintKey.setPressed(false);
            client.options.forwardKey.setPressed(true);
        } else {
            boolean straight = lookHuman(client, player, targetVec, wantSprint);
            client.options.forwardKey.setPressed(true);
            client.options.sprintKey.setPressed(wantSprint && straight && player.getHungerManager().getFoodLevel() > 6);
            if (wantSprint && straight && rng.nextDouble() < s.wTapChance * 0.18) {
                wTapTicks = 2 + rng.nextInt(3);
            }
        }

        // Imperfect A/D weave / correction instead of hugging centerline
        if (strafeTicks > 0) {
            strafeTicks--;
            client.options.leftKey.setPressed(strafeDir < 0);
            client.options.rightKey.setPressed(strafeDir > 0);
        } else {
            client.options.leftKey.setPressed(false);
            client.options.rightKey.setPressed(false);
            if (rng.nextDouble() < s.strafeWeaveRate * 0.09) {
                strafeDir = rng.nextBoolean() ? -1 : 1;
                strafeTicks = 2 + rng.nextInt(6);
            }
        }

        boolean safeToSprintJump = wantSprint && player.isOnGround() && jumpCooldown <= 0
                && rng.nextDouble() < Math.max(0.03, Math.min(0.24, s.sprintJumpChance));
        if (needJump || safeToSprintJump) {
            client.options.jumpKey.setPressed(true);
            jumpCooldown = (int) Math.max(10, Math.min(40, s.avgJumpInterval * (0.65 + rng.nextDouble() * 0.75)));
        } else {
            client.options.jumpKey.setPressed(false);
        }
    }

    /**
     * Saccadic (burst + rest) camera controller with GCD quantization and real micro-drift replay.
     * Looks like a real hand moving a mouse in discrete flicks, NOT a smooth tracking bot.
     */
    private static boolean lookHuman(MinecraftClient client, ClientPlayerEntity player, Vec3d targetVec, boolean movingFast) {
        HumanStyle.Profile s = HumanStyle.get();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        Vec3d eye = player.getEyePos();
        double dx = targetVec.x - eye.x;
        double dz = targetVec.z - eye.z;
        double dy = targetVec.y - eye.y;
        double horiz = Math.hypot(dx, dz);

        // Occasional quick natural side-glance while running straight in city
        if (glanceTicksLeft > 0) {
            glanceTicksLeft--;
            if (glanceTicksLeft == 0) glanceOffsetYaw = 0.0f;
        } else if (movingFast && restTicksLeft > 0 && rng.nextDouble() < 0.008) {
            glanceOffsetYaw = (rng.nextBoolean() ? 1 : -1) * (12.0f + rng.nextFloat() * 16.0f);
            glanceTicksLeft = 6 + rng.nextInt(10);
        }

        float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz)) + glanceOffsetYaw;
        float desiredPitch = movingFast
                ? (float) MathHelper.clamp(s.cruisePitch + (rng.nextDouble() - 0.5) * s.cruisePitchSpread * 0.7, -20.0, 28.0)
                : (float) MathHelper.clamp(-Math.toDegrees(Math.atan2(dy, Math.max(0.2, horiz))), -45.0, 45.0);

        float yawDiff = MathHelper.wrapDegrees(targetYaw - player.getYaw());
        float pitchDiff = desiredPitch - player.getPitch();

        float dYaw = 0.0f;
        float dPitch = 0.0f;

        if (flickTicksLeft > 0) {
            // Execute active discrete hand flick (non-uniform deceleration per tick)
            float jitterScale = 0.78f + rng.nextFloat() * 0.44f;
            dYaw = flickStepYaw * jitterScale;
            dPitch = flickStepPitch * jitterScale;
            flickStepYaw *= 0.80f;
            flickStepPitch *= 0.78f;
            flickTicksLeft--;
            if (flickTicksLeft == 0) {
                // Rest hand briefly after a flick instead of gliding forever
                restTicksLeft = Math.max(2, (int) Math.round(s.holdTicksMean * (0.45 + rng.nextDouble() * 0.9)));
            }
        } else {
            double deadzone = Math.max(4.0, Math.min(11.0, s.deadzoneYawDeg + (rng.nextDouble() - 0.5) * 3.0));
            boolean urgentTurn = Math.abs(yawDiff) > 22.0f;
            if (restTicksLeft > 0 && !urgentTurn) {
                restTicksLeft--;
                // Mostly still; occasionally replay a real captured tiny drift snippet
                if (rng.nextDouble() < 0.25) {
                    float[] drift = HumanStyle.sampleStraightDrift();
                    if (drift != null) {
                        dYaw = drift[0] * 0.8f;
                        dPitch = drift[1] * 0.8f;
                    }
                }
            } else if (Math.abs(yawDiff) > deadzone || Math.abs(pitchDiff) > 9.0f) {
                // Start a fresh discrete flick burst (2-4 ticks)
                int burstTicks = Math.abs(yawDiff) > 35.0f ? 3 + rng.nextInt(2) : 2 + rng.nextInt(2);
                float overshoot = 0.0f;
                if (Math.abs(yawDiff) > 24.0f && rng.nextDouble() < s.overshootRate) {
                    overshoot = Math.copySign((float) (s.overshootDeg * (0.6 + rng.nextDouble() * 0.9)), yawDiff);
                }
                float totalYaw = yawDiff + overshoot;
                float peak = (float) Math.max(6.0, Math.min(34.0,
                        s.turnSpeedMean + (rng.nextDouble() - 0.4) * s.turnSpeedSpread * 1.6));
                flickStepYaw = MathHelper.clamp(totalYaw / burstTicks * 1.15f, -peak, peak);
                flickStepPitch = MathHelper.clamp(pitchDiff / burstTicks * 0.9f, -9.0f, 9.0f);
                flickTicksLeft = burstTicks;
            }
        }

        // Quantize to player's real Minecraft mouse sensitivity GCD!
        float gcd = mouseGcd(client);
        if (gcd > 0.0001f) {
            dYaw = Math.round(dYaw / gcd) * gcd;
            dPitch = Math.round(dPitch / gcd) * gcd;
        }

        if (dYaw != 0.0f || dPitch != 0.0f) {
            player.setYaw(player.getYaw() + dYaw);
            player.setPitch(MathHelper.clamp(player.getPitch() + dPitch, -89.0f, 89.0f));
        }

        return Math.abs(yawDiff) < 38.0f;
    }

    private static float mouseGcd(MinecraftClient client) {
        double sens = client.options.getMouseSensitivity().getValue();
        double f = sens * 0.6 + 0.2;
        return (float) (f * f * f * 1.2);
    }

    static void stop(MinecraftClient client) {
        if (driving) {
            releaseAll(client);
            driving = false;
            flickTicksLeft = 0;
            restTicksLeft = 0;
            strafeTicks = 0;
            pauseTicks = 0;
            wTapTicks = 0;
            glanceOffsetYaw = 0.0f;
            glanceTicksLeft = 0;
        }
    }

    private static void releaseMoveKeys(MinecraftClient client) {
        if (client == null || client.options == null) return;
        client.options.forwardKey.setPressed(false);
        client.options.sprintKey.setPressed(false);
        client.options.leftKey.setPressed(false);
        client.options.rightKey.setPressed(false);
        client.options.jumpKey.setPressed(false);
    }

    static void releaseAll(MinecraftClient client) {
        releaseMoveKeys(client);
        if (client != null && client.options != null) {
            client.options.sneakKey.setPressed(false);
        }
    }
}
