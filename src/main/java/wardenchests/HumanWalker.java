package wardenchests;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Human-like walking & camera imitation engine driven by HumanStyle.
 * Used in BOTH scenarios:
 *  1) Walking along optimal / favorite chest routes in the Warden city.
 *  2) Walking to base storage / supply chests during AutoActions logistics.
 */
final class HumanWalker {
    private static boolean driving;
    private static int yieldTicks; // yields smoothly if player presses manual keys
    private static int pauseTicks;
    private static int strafeTicks;
    private static int strafeDir;
    private static float overshootPending;
    private static int jumpCooldown;
    private static double swayPhase;
    private static float yawVel;
    private static float pitchVel;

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

    /** Called every tick for city route walking when AutoActions isn't taking over base walking. */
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
            // Arrived near chest: gently glance toward it without jittering
            releaseMoveKeys(client);
            driving = true;
            lookSmooth(player, next.centre(), false);
            return;
        }
        walkAlongPath(client, path, goal, true);
    }

    /** Called by AutoActions when walking to a base storage or supply chest. Returns true when close enough. */
    static boolean walkToBaseChest(MinecraftClient client, BlockPos target) {
        ClientPlayerEntity player = client.player;
        if (player == null || !player.isAlive()) {
            return false;
        }
        if (!ChestConfig.get().autoWalk) {
            // Respect the main menu toggle: do not auto-walk when toggle is OFF.
            stop(client);
            return false;
        }
        Vec3d center = Vec3d.ofCenter(target);
        double distSq = player.squaredDistanceTo(center);
        if (distSq <= 9.0) {
            stop(client);
            lookSmooth(player, center, false);
            return true;
        }
        List<BlockPos> path = PathFinder.path(target);
        if (!path.isEmpty()) {
            walkAlongPath(client, path, target, false);
        } else {
            // Soft direct fallback while A* computes
            driveTowards(client, center, false, false);
        }
        return false;
    }

    private static void walkAlongPath(MinecraftClient client, List<BlockPos> path, BlockPos finalGoal, boolean allowSprint) {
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
        // Look ahead 2-3 blocks like a real human instead of staring at feet
        int lookIdx = Math.min(path.size() - 1, nearest + (allowSprint ? 3 : 2));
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

        // Yield gracefully if user actively overrides with manual strafe/back keys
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

        // Occasional natural micro-hesitation pause learned from player
        if (pauseTicks > 0) {
            pauseTicks--;
            client.options.forwardKey.setPressed(false);
            client.options.sprintKey.setPressed(false);
            return;
        }
        if (wantSprint && rng.nextDouble() < s.pauseChance * 0.15) {
            pauseTicks = 2 + rng.nextInt(4);
            return;
        }

        boolean straight = lookSmooth(player, targetVec, wantSprint);
        client.options.forwardKey.setPressed(true);
        client.options.sprintKey.setPressed(wantSprint && straight && player.getHungerManager().getFoodLevel() > 6);

        // Learned A/D micro-strafe weave instead of robotic straight line
        if (strafeTicks > 0) {
            strafeTicks--;
            client.options.leftKey.setPressed(strafeDir < 0);
            client.options.rightKey.setPressed(strafeDir > 0);
        } else {
            client.options.leftKey.setPressed(false);
            client.options.rightKey.setPressed(false);
            if (straight && rng.nextDouble() < s.strafeWeaveRate * 0.08) {
                strafeDir = rng.nextBoolean() ? -1 : 1;
                strafeTicks = 2 + rng.nextInt(4);
            }
        }

        // Jump logic: step-up, learned trails jump, or natural sprint-jump cadence
        boolean safeToSprintJump = wantSprint && straight && player.isOnGround() && jumpCooldown <= 0
                && rng.nextDouble() < Math.max(0.03, Math.min(0.22, s.sprintJumpChance));
        if (needJump || safeToSprintJump) {
            client.options.jumpKey.setPressed(true);
            jumpCooldown = (int) Math.max(10, Math.min(35, s.avgJumpInterval * (0.75 + rng.nextDouble() * 0.5)));
        } else {
            client.options.jumpKey.setPressed(false);
        }
    }

    /** Spring-damped human camera turn with subtle micro-sway and occasional slight overshoot. */
    private static boolean lookSmooth(ClientPlayerEntity player, Vec3d targetVec, boolean movingFast) {
        HumanStyle.Profile s = HumanStyle.get();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        Vec3d eye = player.getEyePos();
        double dx = targetVec.x - eye.x;
        double dz = targetVec.z - eye.z;
        double dy = targetVec.y - eye.y;
        double horiz = Math.hypot(dx, dz);

        float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float desiredPitch = movingFast
                ? (float) MathHelper.clamp(s.cruisePitch + (rng.nextDouble() - 0.5) * s.cruisePitchSpread * 0.35, -18.0, 22.0)
                : (float) MathHelper.clamp(-Math.toDegrees(Math.atan2(dy, Math.max(0.2, horiz))), -45.0, 45.0);

        float yawDiff = MathHelper.wrapDegrees(targetYaw - player.getYaw());
        float pitchDiff = desiredPitch - player.getPitch();

        // Trigger occasional human overshoot on larger turns
        if (Math.abs(yawDiff) > 28.0f && overshootPending == 0.0f && rng.nextDouble() < s.overshootRate * 0.35) {
            overshootPending = Math.copySign((float) (s.overshootDeg * (0.6 + rng.nextDouble() * 0.8)), yawDiff);
        }
        float effectiveYawDiff = yawDiff + overshootPending;
        overshootPending *= 0.72f;
        if (Math.abs(overshootPending) < 0.25f) overshootPending = 0.0f;

        // Learned turn speed with mild random variance
        float maxYawStep = (float) Math.max(4.5, Math.min(28.0,
                s.turnSpeedMean + (rng.nextDouble() - 0.5) * s.turnSpeedSpread * 1.4));
        float desiredYawVel = MathHelper.clamp(effectiveYawDiff * 0.38f, -maxYawStep, maxYawStep);
        yawVel = yawVel * 0.45f + desiredYawVel * 0.55f;

        float desiredPitchVel = MathHelper.clamp(pitchDiff * 0.26f, -6.5f, 6.5f);
        pitchVel = pitchVel * 0.55f + desiredPitchVel * 0.45f;

        // Subtle organic breathing/hand sway
        swayPhase += 0.14 + rng.nextDouble() * 0.06;
        float swayYaw = (float) (Math.sin(swayPhase) * s.yawJitter * 0.65);
        float swayPitch = (float) (Math.cos(swayPhase * 0.73) * s.pitchJitter * 0.65);

        player.setYaw(player.getYaw() + yawVel + swayYaw);
        player.setPitch(MathHelper.clamp(player.getPitch() + pitchVel + swayPitch, -89.0f, 89.0f));

        return Math.abs(yawDiff) < 35.0f;
    }

    static void stop(MinecraftClient client) {
        if (driving) {
            releaseAll(client);
            driving = false;
            overshootPending = 0.0f;
            yawVel = 0.0f;
            pitchVel = 0.0f;
            strafeTicks = 0;
            pauseTicks = 0;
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
