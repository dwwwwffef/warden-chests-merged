package wardenchests;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

/**
 * Profile-driven human walking & camera engine with:
 *  - Soft corridor & on-the-fly path/camera adaptation to the player's real vector and view
 *  - Authentic replay of recorded yaw/pitch velocity distributions, pauses & micro-corrections
 *  - Strict p92 + hard per-tick turn clamp and acceleration smoothing (no snaps, no jitter)
 *  - Goal sanity check + multi-angle local escape + stuck recovery / route rebuild
 *  - Strict launch lock until training == 100% AND validation accuracy >= 90%
 */
final class HumanWalker {
    private static final double STUCK_SPEED_THRESHOLD = 0.045;
    private static final int STUCK_TRIGGER_TICKS = 16; // ~0.8s sustained stall before recovery
    private static final int WALL_TRIGGER_TICKS = 4; // require brief sustained block, not 1 tick
    private static final int MAX_RECOVERY_ATTEMPTS = 4;
    private static final int NO_GOAL_PROGRESS_LIMIT = 80; // ~4.0s without approaching active goal
    private static final int WRONG_WAY_LIMIT = 30;
    private static final long REROUTE_COOLDOWN_MS = 3000L; // minimum 3.0s cooldown between reroutes
    private static final double CLOSE_GOAL_PRIORITY_DIST = 10.0; // prioritize nearby goal over reroute/search
    private static final double SOFT_CORRIDOR_HALF_WIDTH = 0.45;
    private static final float MAX_YAW_STEP_HARD = 8.0f;
    private static final float MAX_PITCH_STEP_HARD = 4.0f;
    private static final float MAX_YAW_ACCEL = 2.0f;
    private static final float MAX_PITCH_ACCEL = 1.0f;
    private static final float MIN_WALK_PITCH = -10.0f; // prevent tilting up into ceiling during pathing/avoidance
    private static final float MAX_WALK_PITCH = 28.0f;
    private static final float MIN_NEAR_GOAL_PITCH = -24.0f;
    private static final float MAX_NEAR_GOAL_PITCH = 34.0f;
    private static final float MANUAL_STEER_THRESHOLD = 3.5f;

    private static boolean driving;
    private static int yieldTicks;
    private static int pauseTicks;
    private static int wTapTicks;
    private static int strafeTicks;
    private static int strafeDir;
    private static int jumpCooldown;

    // Profile-driven camera state (discrete adjustments + real pause runs + smoothing)
    private static int burstTicksLeft;
    private static int restTicksLeft;
    private static float glanceOffsetYaw;
    private static final Flick FLICK = new Flick();
    private static int glanceTicksLeft;
    private static float lastAppliedDYaw;
    private static float lastAppliedDPitch;
    private static float lastCommandedYaw;
    private static float lastCommandedPitch;
    private static boolean hasCommandedAngles;
    private static int manualSteerCooldownTicks;
    private static float cruisePitchTarget;
    private static int cruisePitchHoldTicks;
    private static Vec3d smoothedTargetVec;
    private static int segmentBlendTicks;

    // Collision, goal sanity & stuck recovery state
    private static double lastTickX;
    private static double lastTickZ;
    private static boolean hasLastPos;
    private static int stuckTicks;
    private static int wallTicks;
    private static int wrongWayTicks;
    private static int noGoalProgressTicks;
    private static double bestGoalDist = Double.MAX_VALUE;
    private static int recoveryTicksLeft;
    private static int recoveryBackTicks;
    private static int recoveryStrafeDir;
    private static float recoveryYawBias;
    private static float recoveryTargetYaw;
    private static int recoveryAttempts;
    private static long lastRerouteAtMs;
    private static BlockPos trackedGoal;
    private static Vec3d activeOpenTarget;
    private static double activeOpenStopDist = 3.0;
    private static Vec3d activeChestAimTarget;
    private static Vec3d lastProgressAnchor;
    private static boolean baseGoalSkipped;
    private static int nearChestTicks;
    private static Vec3d learnedStand;

    // HUD lock notification badge state
    private static String lockedNoticeText = "";
    private static long lockedNoticeUntilMs;

    private HumanWalker() {
    }

    static Vec3d chestAimPoint(BlockPos chest) {
        return activeChestAimTarget != null && chest.equals(trackedGoal) ? activeChestAimTarget : Vec3d.ofCenter(chest);
    }

    static boolean isDriving() {
        return driving;
    }

    static boolean consumeBaseGoalSkipped() {
        boolean v = baseGoalSkipped;
        baseGoalSkipped = false;
        return v;
    }

    static String lockedNoticeText() {
        if (System.currentTimeMillis() > lockedNoticeUntilMs) {
            return "";
        }
        return lockedNoticeText;
    }

    static float lockedNoticeAlpha() {
        long left = lockedNoticeUntilMs - System.currentTimeMillis();
        if (left <= 0) return 0.0f;
        return left < 800L ? left / 800.0f : 1.0f;
    }

    static void notifyLocked(MinecraftClient client) {
        String msg = HumanStyle.lockReasonShort();
        lockedNoticeText = msg;
        lockedNoticeUntilMs = System.currentTimeMillis() + 4000L;
        if (client != null && client.player != null) {
            client.player.sendMessage(Text.literal("§c[Warden] §f" + msg), true);
        }
    }

    /** Toggles auto-walk only if BOTH 100% training AND >=90% validation pass. */
    static boolean trySetEnabled(MinecraftClient client, boolean enabled) {
        if (enabled && !HumanStyle.isWalkUnlocked()) {
            ChestConfig.get().autoWalk = false;
            ChestConfig.save();
            stop(client);
            notifyLocked(client);
            return false;
        }
        boolean was = ChestConfig.get().autoWalk;
        ChestConfig.get().autoWalk = enabled;
        ChestConfig.save();
        if (!enabled) {
            AutoActions.cancel(client);
        } else if (!was) {
            AutoActions.onWalkEnabled(client);
        }
        return true;
    }

    static void setEnabled(MinecraftClient client, boolean enabled) {
        trySetEnabled(client, enabled);
    }

    static void tickCityRoute(MinecraftClient client) {
        ChestConfig cfg = ChestConfig.get();
        if (!cfg.autoWalk || !cfg.warden || !cfg.route || AutoActions.isWalkingBase()) {
            if (!AutoActions.isWalkingBase()) {
                stop(client);
            }
            return;
        }
        if (!HumanStyle.isWalkUnlocked()) {
            cfg.autoWalk = false;
            ChestConfig.save();
            stop(client);
            notifyLocked(client);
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
        updateGoalTracking(client.world, player, goal);

        double dist = player.getEyePos().distanceTo(next.centre());
        boolean usable = dist <= 3.8 && PathFinder.sees(player.getEyePos(), goal);
        nearChestTicks = usable ? nearChestTicks + 1 : 0;
        if (canStepToStand(client.world, player)) {
            driveTowards(client, learnedStand.add(0, 1.2, 0), false, false, world, goal, true);
            return;
        }
        if (usable && (learnedStand != null || dist <= activeOpenStopDist || nearChestTicks > 60)) {
            releaseMoveKeys(client);
            driving = true;
            resetStuckState();
            return; // Loot turns to the chest and opens it
        }
        List<BlockPos> path = PathFinder.path(goal);
        if (path.isEmpty()) {
            if (dist <= CLOSE_GOAL_PRIORITY_DIST && canGoDirect(player, goal)
                    && !wardenAhead(player, List.of(goal))) {
                Vec3d targetVec = activeOpenTarget != null && dist > 2.2 ? activeOpenTarget : next.centre();
                driveTowards(client, targetVec, false, false, world, goal, true);
                return;
            }
            stop(client);
            return;
        }
        if (wardenAhead(player, path)) {
            stop(client); // an old path leads towards a warden: wait for the new one
            return;
        }
        if (atDeadEnd(player, path)) {
            stop(client); // the route watcher moves on to another chest
            return;
        }
        walkAlongPath(client, path, true, world, goal, true);
    }

    /** Whether the next blocks lead closer to a warden than allowed (15 blocks). */
    private static boolean wardenAhead(ClientPlayerEntity player, List<BlockPos> path) {
        Vec3d me = player.getEntityPos();
        for (ChestTracker.Sighting seen : ChestTracker.SIGHTINGS.values()) {
            double now = seen.pos().distanceTo(me);
            for (BlockPos p : path) {
                Vec3d at = Vec3d.ofBottomCenter(p);
                double away = seen.pos().distanceTo(at);
                if (at.distanceTo(me) <= 6.0 && away < 15.0 && away < now - 0.7) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Close to the learned spot with a free straight way to it: finish by walking there. */
    private static boolean canStepToStand(World world, ClientPlayerEntity player) {
        if (learnedStand == null || nearChestTicks > 60) {
            return false;
        }
        double flat = Math.hypot(learnedStand.x - player.getX(), learnedStand.z - player.getZ());
        return flat > 0.5 && flat <= 3.0 && Math.abs(learnedStand.y - player.getY()) <= 0.6
                && PathFinder.canWalkStraight(world, player.getEntityPos(), BlockPos.ofFloored(learnedStand));
    }

    private static boolean canGoDirect(ClientPlayerEntity player, BlockPos goal) {
        return Math.abs(goal.getY() - player.getY()) <= 1.5 && PathFinder.sees(player.getEyePos(), goal);
    }

    /** At the end of a path that stops short of the chest, for example right under it. */
    private static boolean atDeadEnd(ClientPlayerEntity player, List<BlockPos> path) {
        return !PathFinder.complete()
                && path.get(path.size() - 1).getSquaredDistance(player.getBlockPos()) <= 2;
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
        if (!HumanStyle.isWalkUnlocked()) {
            ChestConfig.get().autoWalk = false;
            ChestConfig.save();
            stop(client);
            notifyLocked(client);
            return false;
        }
        updateGoalTracking(client.world, player, target);
        Vec3d center = Vec3d.ofCenter(target);
        double stopDist = MathHelper.clamp(activeOpenStopDist, 2.0, 3.6);
        boolean usable = player.getEyePos().squaredDistanceTo(center) <= 3.8 * 3.8
                && PathFinder.sees(player.getEyePos(), target);
        nearChestTicks = usable ? nearChestTicks + 1 : 0;
        // Stop where the player usually opens chests from; if that spot cannot be reached, open from here
        if (canStepToStand(client.world, player)) {
            driveTowards(client, learnedStand.add(0, 1.2, 0), false, false, null, target, false);
            return false;
        }
        if (usable && (learnedStand != null || player.squaredDistanceTo(center) <= stopDist * stopDist
                || nearChestTicks > 60)) {
            releaseMoveKeys(client);
            return true;
        }
        List<BlockPos> path = PathFinder.path(target);
        if (!path.isEmpty()) {
            if (atDeadEnd(player, path)) {
                releaseMoveKeys(client);
            } else {
                walkAlongPath(client, path, player.squaredDistanceTo(center) > 36.0, null, target, false);
            }
        } else if (canGoDirect(player, target)) {
            Vec3d targetVec = activeOpenTarget != null && player.squaredDistanceTo(center) > 4.0
                    ? activeOpenTarget : center;
            driveTowards(client, targetVec, false, false, null, target, false);
        } else {
            releaseMoveKeys(client);
        }
        return false;
    }

    private static void updateGoalTracking(World world, ClientPlayerEntity player, BlockPos goal) {
        double distToGoal = Math.hypot(goal.getX() + 0.5 - player.getX(), goal.getZ() + 0.5 - player.getZ());
        if (trackedGoal == null || !trackedGoal.equals(goal)) {
            trackedGoal = goal;
            recoveryAttempts = 0;
            nearChestTicks = 0;
            stuckTicks = 0;
            wallTicks = 0;
            wrongWayTicks = 0;
            noGoalProgressTicks = 0;
            bestGoalDist = distToGoal;
            recoveryTicksLeft = 0;
            recoveryBackTicks = 0;
            segmentBlendTicks = 12;
            lastProgressAnchor = new Vec3d(player.getX(), player.getY(), player.getZ());
            pickOpenStanceForGoal(world, player, goal);
        } else {
            if (distToGoal < bestGoalDist - 0.5) {
                bestGoalDist = distToGoal;
                noGoalProgressTicks = 0;
            }
            if (lastProgressAnchor != null) {
                double moved = Math.hypot(player.getX() - lastProgressAnchor.x, player.getZ() - lastProgressAnchor.z);
                if (moved > 3.5) {
                    lastProgressAnchor = new Vec3d(player.getX(), player.getY(), player.getZ());
                    recoveryAttempts = 0;
                }
            }
        }
    }

    private static void pickOpenStanceForGoal(World world, ClientPlayerEntity player, BlockPos goal) {
        Vec3d center = Vec3d.ofCenter(goal);
        activeChestAimTarget = HumanStyle.sampleChestAimTarget(goal);
        learnedStand = ChestAim.stand(world, ChestTracker.worldKey(MinecraftClient.getInstance()), goal);
        HumanStyle.ChestOpenStance stance = HumanStyle.sampleChestOpenStance();
        if (stance != null) {
            double candDist = MathHelper.clamp(stance.dist, 1.8, 3.6);
            Vec3d direct = new Vec3d(center.x + stance.relX, center.y, center.z + stance.relZ);
            if (world == null || isClearStandSpot(world, direct)) {
                activeOpenTarget = direct;
                activeOpenStopDist = candDist;
                return;
            }
            // If exact learned side is blocked by a wall at this chest, keep the learned distance on an open side
            double baseAngle = Math.atan2(player.getZ() - center.z, player.getX() - center.x);
            double[] offsets = {0.0, 0.55, -0.55, 1.1, -1.1};
            for (double angOff : offsets) {
                double ang = baseAngle + angOff;
                Vec3d alt = new Vec3d(center.x + Math.cos(ang) * candDist, center.y, center.z + Math.sin(ang) * candDist);
                if (isClearStandSpot(world, alt)) {
                    activeOpenTarget = alt;
                    activeOpenStopDist = candDist;
                    return;
                }
            }
        }
        // Fallback: natural slight variation around the player's approach angle instead of one fixed point
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double randDist = 2.2 + rng.nextDouble() * 1.1;
        double baseAngle = Math.atan2(player.getZ() - center.z, player.getX() - center.x);
        double ang = baseAngle + (rng.nextDouble() - 0.5) * 0.9;
        activeOpenTarget = new Vec3d(center.x + Math.cos(ang) * randDist, center.y, center.z + Math.sin(ang) * randDist);
        activeOpenStopDist = randDist;
    }

    private static boolean isClearStandSpot(World world, Vec3d spot) {
        BlockPos bp = BlockPos.ofFloored(spot.x, spot.y, spot.z);
        return world.getBlockState(bp).getCollisionShape(world, bp).isEmpty()
                && world.getBlockState(bp.up()).getCollisionShape(world, bp.up()).isEmpty();
    }

    private static void walkAlongPath(MinecraftClient client, List<BlockPos> path, boolean allowSprint,
                                      String world, BlockPos goal, boolean cityRoute) {
        ClientPlayerEntity player = client.player;
        double px = player.getX();
        double pz = player.getZ();
        Vec3d lookVec = horizontalLookVec(player.getYaw());
        Vec3d vel = player.getVelocity();
        double hSpeed = Math.hypot(vel.x, vel.z);
        Vec3d heading = hSpeed > 0.08
                ? new Vec3d(vel.x / hSpeed, 0.0, vel.z / hSpeed)
                : lookVec;

        // Pick anchor along path, preferring waypoints slightly ahead along player's real vector
        int nearest = 0;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < path.size(); i++) {
            BlockPos p = path.get(i);
            double wx = p.getX() + 0.5 - px;
            double wz = p.getZ() + 0.5 - pz;
            double dist = Math.hypot(wx, wz);
            double aheadBonus = 0.0;
            if (dist > 0.25 && dist < 5.0) {
                double align = (wx * heading.x + wz * heading.z) / dist;
                // Prefer waypoints the player is already steering toward (cutting corners/turning early)
                if (align > 0.25) {
                    aheadBonus = align * 0.9;
                }
            }
            // A path block one floor up or down is not near, even when it is right overhead
            double score = dist - aheadBonus + 2.0 * Math.max(0.0, Math.abs(p.getY() - player.getY()) - 0.6);
            if (score < bestScore) {
                bestScore = score;
                nearest = i;
            }
        }

        // Adaptive look-ahead: farther when moving fast & straight, closer when turning
        int baseLook = allowSprint ? (hSpeed > 0.2 ? 4 : 3) : 2;
        int lookIdx = Math.min(path.size() - 1, nearest + baseLook);
        while (lookIdx > nearest + 1
                && !PathFinder.canWalkStraight(client.world, player.getEntityPos(), path.get(lookIdx))) {
            lookIdx--;
        }
        BlockPos prevPos = path.get(Math.min(path.size() - 1, nearest));
        BlockPos lookPos = path.get(lookIdx);

        double baseX = lookPos.getX() + 0.5;
        double baseY = lookPos.getY() + 0.15;
        double baseZ = lookPos.getZ() + 0.5;

        // Soft corridor offset: preserve player's natural lateral line instead of snapping rigidly to centerline
        boolean trailJump = nearest + 1 < path.size() && Trails.isJump(path.get(nearest), path.get(nearest + 1));
        boolean stepUp = lookPos.getY() > player.getBlockPos().getY() || player.horizontalCollision;
        boolean tightStep = trailJump || stepUp || Math.abs(lookPos.getY() - prevPos.getY()) > 0;
        if (!tightStep && lookIdx > nearest) {
            double segX = lookPos.getX() - prevPos.getX();
            double segZ = lookPos.getZ() - prevPos.getZ();
            double segLen = Math.hypot(segX, segZ);
            if (segLen > 0.5) {
                double dirX = segX / segLen;
                double dirZ = segZ / segLen;
                double perpX = -dirZ;
                double perpZ = dirX;
                double lateralOffset = (px - (prevPos.getX() + 0.5)) * perpX + (pz - (prevPos.getZ() + 0.5)) * perpZ;
                double clampedOffset = MathHelper.clamp(lateralOffset, -SOFT_CORRIDOR_HALF_WIDTH, SOFT_CORRIDOR_HALF_WIDTH);
                // Smoothly blend 70% of player's natural lateral line into the look-ahead target
                baseX += perpX * clampedOffset * 0.7;
                baseZ += perpZ * clampedOffset * 0.7;
            }
        }

        Vec3d rawTarget = new Vec3d(baseX, baseY, baseZ);
        double distToAnchor = Math.hypot(prevPos.getX() + 0.5 - px, prevPos.getZ() + 0.5 - pz);
        driveTowards(client, rawTarget, allowSprint && distToAnchor > 1.2, trailJump || stepUp, world, goal, cityRoute);
    }

    private static void driveTowards(MinecraftClient client, Vec3d rawTargetVec, boolean wantSprint, boolean needJump,
                                     String world, BlockPos goal, boolean cityRoute) {
        ClientPlayerEntity player = client.player;
        World level = client.world;
        HumanStyle.Profile s = HumanStyle.get();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        if (yieldTicks > 0) {
            yieldTicks--;
            driving = false;
            hasLastPos = false;
            hasCommandedAngles = false;
            return;
        }
        if (client.options.backKey.isPressed() && !driving) {
            yieldTicks = 12;
            return;
        }

        driving = true;
        if (jumpCooldown > 0) jumpCooldown--;
        if (segmentBlendTicks > 0) segmentBlendTicks--;

        double curX = player.getX();
        double curZ = player.getZ();
        double horizSpeed = hasLastPos ? Math.hypot(curX - lastTickX, curZ - lastTickZ) : 1.0;
        lastTickX = curX;
        lastTickZ = curZ;
        hasLastPos = true;

        // Smooth waypoint/segment transitions so targetYaw never jumps between blocks
        Vec3d targetVec = rawTargetVec;
        if (smoothedTargetVec == null || smoothedTargetVec.distanceTo(rawTargetVec) > 5.0) {
            smoothedTargetVec = rawTargetVec;
        } else {
            double blend = segmentBlendTicks > 0 ? 0.22 : 0.38;
            smoothedTargetVec = new Vec3d(
                    MathHelper.lerp(blend, smoothedTargetVec.x, rawTargetVec.x),
                    MathHelper.lerp(blend, smoothedTargetVec.y, rawTargetVec.y),
                    MathHelper.lerp(blend, smoothedTargetVec.z, rawTargetVec.z)
            );
            targetVec = smoothedTargetVec;
        }

        // Prevent smoothedTargetVec from lagging through a wall corner
        Vec3d curEye = player.getEyePos();
        Vec3d toSmoothed = new Vec3d(targetVec.x - curX, 0.0, targetVec.z - curZ);
        if (level != null && toSmoothed.lengthSquared() > 1.0e-4) {
            if (classifyObstacle(level, player, toSmoothed.normalize()) >= 2) {
                smoothedTargetVec = rawTargetVec;
                targetVec = rawTargetVec;
            }
        }

        // Goal sanity check: ensure movement vector actually progresses toward active chest/goal
        Vec3d toGoal = goal != null
                ? new Vec3d(goal.getX() + 0.5 - curX, 0.0, goal.getZ() + 0.5 - curZ)
                : Vec3d.ZERO;
        double goalDist = toGoal.length();
        Vec3d goalDir = goalDist > 1.0e-3 ? toGoal.multiply(1.0 / goalDist) : horizontalLookVec(player.getYaw());

        Vec3d toTarget = new Vec3d(targetVec.x - curX, 0.0, targetVec.z - curZ);
        Vec3d moveDir = toTarget.lengthSquared() > 1.0e-4 ? toTarget.normalize() : goalDir;

        if (goal != null && goalDist > 4.0) {
            double goalAlign = moveDir.x * goalDir.x + moveDir.z * goalDir.z;
            if (goalAlign < -0.25) {
                wrongWayTicks++;
                int directObstacle = level != null ? classifyObstacle(level, player, goalDir) : 0;
                if (directObstacle < 2) {
                    targetVec = curEye.add(goalDir.multiply(Math.min(4.0, goalDist)));
                    smoothedTargetVec = targetVec;
                    moveDir = goalDir;
                    wrongWayTicks = Math.max(0, wrongWayTicks - 2);
                }
            } else {
                wrongWayTicks = Math.max(0, wrongWayTicks - 2);
            }
        }

        // Check obstacles BOTH along desired path (moveDir) AND along actual player facing direction (where W goes!)
        Vec3d facingDir = horizontalLookVec(player.getYaw());
        int obstacleAhead = level != null ? classifyObstacle(level, player, moveDir) : 0;
        int facingObstacle = level != null ? classifyObstacle(level, player, facingDir) : 0;
        boolean wallInFront = facingObstacle >= 2 || (player.horizontalCollision && obstacleAhead >= 2);
        boolean airborneOrJumping = !player.isOnGround() || client.options.jumpKey.isPressed();
        if (wallInFront && !airborneOrJumping) {
            wallTicks++;
        } else if (!wallInFront) {
            wallTicks = Math.max(0, wallTicks - 2);
        }

        // Track stuck & no-progress conditions (ignore short stops/pauses and mid-jump ticks)
        boolean tryingToMove = client.options.forwardKey.isPressed() || recoveryTicksLeft > 0 || wallInFront;
        if (tryingToMove && pauseTicks <= 0 && !airborneOrJumping) {
            if (horizSpeed < STUCK_SPEED_THRESHOLD || wallInFront) {
                stuckTicks++;
            } else {
                stuckTicks = Math.max(0, stuckTicks - 2);
            }
            noGoalProgressTicks++;
        }

        // Prioritize nearby goal and enforce reroute cooldown so a short stall/jump never resets the target
        boolean closeToGoal = goal != null && goalDist <= CLOSE_GOAL_PRIORITY_DIST;
        boolean hopelessProgress = wrongWayTicks >= WRONG_WAY_LIMIT
                || (noGoalProgressTicks >= NO_GOAL_PROGRESS_LIMIT && recoveryAttempts >= 2);
        if (hopelessProgress && !closeToGoal && level != null && canRerouteNow()) {
            skipAndReroute(client, player, world, goal, cityRoute, "Пересчёт маршрута — тупик/уход от цели");
            return;
        }

        // Stop pushing W into a wall immediately, but wait for sustained block/stall before recovery or reroute
        if (wallInFront && recoveryTicksLeft <= 0) {
            client.options.forwardKey.setPressed(false);
            client.options.sprintKey.setPressed(false);
        }
        if ((wallTicks >= WALL_TRIGGER_TICKS || stuckTicks >= STUCK_TRIGGER_TICKS) && recoveryTicksLeft <= 0 && level != null) {
            recoveryAttempts++;
            stuckTicks = 0;
            wallTicks = 0;

            if (recoveryAttempts >= MAX_RECOVERY_ATTEMPTS) {
                if (!closeToGoal && canRerouteNow()) {
                    skipAndReroute(client, player, world, goal, cityRoute, "Обход стены — пересчёт маршрута");
                    return;
                }
                recoveryAttempts = MAX_RECOVERY_ATTEMPTS - 1;
            }

            // Probe multiple angles around the player and pick the clearest passable direction toward goal
            double[] escape = pickBestEscapeDirection(level, player, facingDir, goalDir);
            float escapeAngleDeg = (float) escape[0];
            double bestClearance = escape[1];

            recoveryStrafeDir = escapeAngleDeg < 0.0f ? -1 : 1;

            // If boxed in on all sides, reroute only when far from goal and cooldown has elapsed
            if (bestClearance < 1.15) {
                if (!closeToGoal && canRerouteNow()) {
                    skipAndReroute(client, player, world, goal, cityRoute, "Путь заблокирован — пересчёт маршрута");
                    return;
                }
                // Keep active goal and perform a gentle local escape step without spamming
                recoveryTicksLeft = 10;
                recoveryBackTicks = 4;
                recoveryYawBias = MathHelper.clamp(escapeAngleDeg, -70.0f, 70.0f);
                recoveryTargetYaw = player.getYaw() + recoveryYawBias;
            } else if (obstacleAhead == 1 && facingObstacle == 1 && recoveryAttempts == 1) {
                client.options.jumpKey.setPressed(true);
                jumpCooldown = 8;
                recoveryTicksLeft = 8;
                recoveryBackTicks = 0;
                recoveryYawBias = 0.0f;
                recoveryTargetYaw = player.getYaw();
            } else if (recoveryAttempts == 1) {
                recoveryTicksLeft = 10;
                recoveryBackTicks = 0;
                recoveryYawBias = MathHelper.clamp(escapeAngleDeg, -70.0f, 70.0f);
                recoveryTargetYaw = player.getYaw() + recoveryYawBias;
            } else {
                recoveryTicksLeft = 16;
                recoveryBackTicks = 5;
                recoveryYawBias = MathHelper.clamp(escapeAngleDeg, -90.0f, 90.0f);
                recoveryTargetYaw = player.getYaw() + recoveryYawBias;
            }
        }

        // Execute active obstacle-avoidance maneuver (NEVER press W into a solid wall!)
        if (recoveryTicksLeft > 0) {
            recoveryTicksLeft--;
            Vec3d steerDir = horizontalLookVec(recoveryTargetYaw);
            Vec3d steerTarget = player.getEyePos().add(steerDir.multiply(4.0));
            lookHuman(client, player, steerTarget, false, false);

            Vec3d actualFacing = horizontalLookVec(player.getYaw());
            int actualObs = level != null ? classifyObstacle(level, player, actualFacing) : 0;
            int steerObstacle = level != null ? classifyObstacle(level, player, steerDir) : 0;
            if (recoveryBackTicks > 0) {
                recoveryBackTicks--;
                client.options.forwardKey.setPressed(false);
                client.options.backKey.setPressed(true);
                client.options.sprintKey.setPressed(false);
            } else {
                client.options.backKey.setPressed(false);
                // Only walk forward once actual facing direction is genuinely passable
                client.options.forwardKey.setPressed(actualObs < 2 && steerObstacle < 2);
                client.options.sprintKey.setPressed(false);
            }
            client.options.leftKey.setPressed(recoveryStrafeDir < 0);
            client.options.rightKey.setPressed(recoveryStrafeDir > 0);
            if ((actualObs == 1 || steerObstacle == 1) && player.isOnGround() && jumpCooldown <= 0) {
                client.options.jumpKey.setPressed(true);
                jumpCooldown = 10;
            } else if (actualObs == 0 && steerObstacle == 0) {
                client.options.jumpKey.setPressed(false);
            }
            if (recoveryTicksLeft == 0) {
                client.options.backKey.setPressed(false);
                recoveryYawBias = 0.0f;
            }
            return;
        }
        client.options.backKey.setPressed(false);

        // Brief human hesitation / micro-pause (only when completely clear)
        if (pauseTicks > 0) {
            pauseTicks--;
            client.options.forwardKey.setPressed(false);
            client.options.sprintKey.setPressed(false);
            return;
        }
        if (wantSprint && obstacleAhead == 0 && facingObstacle == 0 && rng.nextDouble() < s.pauseChance * 0.12) {
            pauseTicks = Math.min(4, Math.max(1, HumanStyle.samplePauseTicks() / 2));
            return;
        }

        boolean nearGoalLook = goal != null && goalDist <= 6.0;
        boolean straight = lookHuman(client, player, targetVec, wantSprint, nearGoalLook);

        // Re-check facing direction AFTER camera turn before pressing W!
        Vec3d postTurnFacing = horizontalLookVec(player.getYaw());
        int postFacingObs = level != null ? classifyObstacle(level, player, postTurnFacing) : 0;
        float offTarget = MathHelper.wrapDegrees(
                (float) Math.toDegrees(Math.atan2(curX - targetVec.x, targetVec.z - curZ)) - player.getYaw());
        // Turn first, then walk: with a slow camera a sharp corner would otherwise be overshot
        boolean canGoForward = postFacingObs < 2 && Math.abs(offTarget) < 70.0f;

        // Occasional W-tap / brief sprint release
        if (wTapTicks > 0) {
            wTapTicks--;
            client.options.sprintKey.setPressed(false);
            client.options.forwardKey.setPressed(canGoForward);
        } else {
            client.options.forwardKey.setPressed(canGoForward);
            client.options.sprintKey.setPressed(wantSprint && straight && canGoForward && obstacleAhead < 2
                    && player.getHungerManager().getFoodLevel() > 6);
            if (wantSprint && straight && canGoForward && rng.nextDouble() < s.wTapChance * 0.12) {
                wTapTicks = 2 + rng.nextInt(3);
            }
        }

        // Subtle natural strafe weave driven by learned strafeWeaveRate (only when open on that side)
        if (strafeTicks > 0) {
            strafeTicks--;
            Vec3d sideDir = new Vec3d(-postTurnFacing.z * strafeDir, 0.0, postTurnFacing.x * strafeDir);
            int sideObs = level != null ? classifyObstacle(level, player, sideDir) : 0;
            if (postFacingObs >= 2 || sideObs >= 2) {
                strafeTicks = 0;
                client.options.leftKey.setPressed(false);
                client.options.rightKey.setPressed(false);
            } else {
                client.options.leftKey.setPressed(strafeDir < 0);
                client.options.rightKey.setPressed(strafeDir > 0);
            }
        } else {
            client.options.leftKey.setPressed(false);
            client.options.rightKey.setPressed(false);
            if (wantSprint && straight && canGoForward && postFacingObs == 0 && obstacleAhead == 0
                    && player.isOnGround() && s.strafeWeaveRate > 0.04
                    && rng.nextDouble() < Math.min(0.06, s.strafeWeaveRate * 0.08)) {
                int dir = rng.nextBoolean() ? 1 : -1;
                Vec3d sideDir = new Vec3d(-postTurnFacing.z * dir, 0.0, postTurnFacing.x * dir);
                if (level == null || classifyObstacle(level, player, sideDir) == 0) {
                    strafeDir = dir;
                    strafeTicks = 2 + rng.nextInt(4);
                }
            }
        }

        boolean autoStepJump = (postFacingObs == 1 || obstacleAhead == 1) && player.isOnGround() && jumpCooldown <= 0;
        boolean safeToSprintJump = wantSprint && straight && postFacingObs == 0 && obstacleAhead == 0
                && player.isOnGround() && jumpCooldown <= 0
                && rng.nextDouble() < Math.max(0.03, Math.min(0.20, s.sprintJumpChance));
        if ((needJump && canGoForward) || autoStepJump || safeToSprintJump) {
            client.options.jumpKey.setPressed(true);
            jumpCooldown = autoStepJump
                    ? 8
                    : (int) Math.max(10, Math.min(40, s.avgJumpInterval * (0.65 + rng.nextDouble() * 0.7)));
        } else {
            client.options.jumpKey.setPressed(false);
        }
    }

    private static boolean canRerouteNow() {
        return System.currentTimeMillis() - lastRerouteAtMs >= REROUTE_COOLDOWN_MS;
    }

    private static void skipAndReroute(MinecraftClient client, ClientPlayerEntity player,
                                       String world, BlockPos goal, boolean cityRoute, String message) {
        long now = System.currentTimeMillis();
        if (now - lastRerouteAtMs < REROUTE_COOLDOWN_MS) {
            return;
        }
        lastRerouteAtMs = now;
        recoveryAttempts = 0;
        wrongWayTicks = 0;
        noGoalProgressTicks = 0;
        stuckTicks = 0;
        wallTicks = 0;
        if (cityRoute && world != null && goal != null) {
            Route.skip(world, goal, now + 60_000L);
            Route.update(client, world);
            if (player != null) {
                player.sendMessage(Text.literal("§e[Warden] §f" + message), true);
            }
            smoothedTargetVec = null;
            segmentBlendTicks = 12;
            releaseMoveKeys(client);
        } else {
            baseGoalSkipped = true;
            smoothedTargetVec = null;
            releaseMoveKeys(client);
        }
    }

    /**
     * Smooth, continuous profile-calibrated camera controller:
     *  - No random side-glances, no uncorrelated micro-jitter, no erratic per-tick speed re-rolls
     *  - Uses player's learned cruisePitch and angular velocity ceiling (p92) smoothly
     *  - Yields cleanly to Loot auto-turn and manual mouse movement
     *  - Continuous proportional velocity with low-pass inertia, acceleration limit, and GCD
     */
    private static boolean lookHuman(MinecraftClient client, ClientPlayerEntity player, Vec3d targetVec,
                                     boolean movingFast, boolean nearGoal) {
        HumanStyle.Profile s = HumanStyle.get();

        // Never fight Loot's auto-turn controller in the same tick
        if (Loot.isTurning()) {
            FLICK.reset();
            hasCommandedAngles = false;
            lastAppliedDYaw *= 0.4f;
            lastAppliedDPitch *= 0.4f;
            return true;
        }

        // Detect manual mouse steering by the player and yield smoothly instead of pulling back
        if (hasCommandedAngles) {
            float extYaw = Math.abs(MathHelper.wrapDegrees(player.getYaw() - lastCommandedYaw));
            float extPitch = Math.abs(player.getPitch() - lastCommandedPitch);
            if (extYaw > MANUAL_STEER_THRESHOLD || extPitch > MANUAL_STEER_THRESHOLD) {
                manualSteerCooldownTicks = 8;
                FLICK.reset();
                lastAppliedDYaw *= 0.25f;
                lastAppliedDPitch *= 0.25f;
                Vec3d eyeNow = player.getEyePos();
                double dist = Math.max(2.0, eyeNow.distanceTo(targetVec));
                smoothedTargetVec = eyeNow.add(horizontalLookVec(player.getYaw()).multiply(dist * 0.5)).add(
                        targetVec.subtract(eyeNow).multiply(0.5));
            }
        }
        if (manualSteerCooldownTicks > 0) {
            manualSteerCooldownTicks--;
            lastCommandedYaw = player.getYaw();
            lastCommandedPitch = player.getPitch();
            hasCommandedAngles = true;
            return true;
        }

        Vec3d eye = player.getEyePos();
        double dx = targetVec.x - eye.x;
        double dz = targetVec.z - eye.z;
        double dy = targetVec.y - eye.y;
        double horiz = Math.hypot(dx, dz);

        float minPitch = nearGoal ? MIN_NEAR_GOAL_PITCH : MIN_WALK_PITCH;
        float maxAllowedPitch = nearGoal ? MAX_NEAR_GOAL_PITCH : MAX_WALK_PITCH;

        float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float desiredPitch = movingFast
                ? (float) MathHelper.clamp(s.cruisePitch, Math.max(minPitch, -8.0f), 24.0f)
                : (float) MathHelper.clamp(-Math.toDegrees(Math.atan2(dy, Math.max(0.2, horiz))), minPitch, maxAllowedPitch);

        float yawDiff = MathHelper.wrapDegrees(targetYaw - player.getYaw());
        float pitchDiff = desiredPitch - player.getPitch();

        float maxYaw = Math.min(HumanStyle.yawMaxPerTick(), MAX_YAW_STEP_HARD);
        float maxPitch = Math.min(HumanStyle.pitchMaxPerTick(), MAX_PITCH_STEP_HARD);
        if (segmentBlendTicks > 0) {
            maxYaw *= 0.78f;
            maxPitch *= 0.78f;
        }

        // Use learned deadzone & discrete mouse-rest pauses while cruising instead of gliding every tick
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float deadzone = movingFast ? MathHelper.clamp((float) s.deadzoneYawDeg * 0.65f, 1.5f, 4.5f) : 0.8f;
        if (restTicksLeft > 0) {
            restTicksLeft--;
            if (Math.abs(yawDiff) <= deadzone * 1.4f && Math.abs(pitchDiff) <= 3.0f) {
                lastAppliedDYaw *= 0.35f;
                lastAppliedDPitch *= 0.35f;
                lastCommandedYaw = player.getYaw();
                lastCommandedPitch = player.getPitch();
                hasCommandedAngles = true;
                return Math.abs(yawDiff) < 38.0f;
            }
            restTicksLeft = 0;
        }

        // Occasional subtle learned overshoot on larger turns, naturally corrected on subsequent ticks
        if (burstTicksLeft > 0) {
            burstTicksLeft--;
            if (!movingFast || nearGoal || Math.abs(yawDiff) <= Math.abs(glanceOffsetYaw) + 1.0f
                    || Math.signum(yawDiff) != Math.signum(glanceOffsetYaw)) {
                glanceOffsetYaw = 0.0f;
                burstTicksLeft = 0;
            }
        } else if (movingFast && Math.abs(yawDiff) > 16.0f && Math.abs(yawDiff) < 110.0f
                && !nearGoal && rng.nextDouble() < Math.min(0.22, s.overshootRate)) {
            float extra = MathHelper.clamp((float) s.overshootDeg * (0.4f + rng.nextFloat() * 0.4f), 0.8f, 2.5f);
            glanceOffsetYaw = Math.copySign(extra, yawDiff);
            burstTicksLeft = 3 + rng.nextInt(3);
        } else {
            glanceOffsetYaw = 0.0f;
        }
        float effectiveYawDiff = yawDiff + glanceOffsetYaw;

        float yawGain = HumanStyle.turnYawGain();
        float pitchGain = HumanStyle.turnPitchGain();
        float maxYawAccel = Math.min(HumanStyle.turnMaxYawAccel(), MAX_YAW_ACCEL);
        float maxPitchAccel = Math.min(HumanStyle.turnMaxPitchAccel(), MAX_PITCH_ACCEL);

        // Smooth proportional target velocity driven by learned human turn gain (holds still inside deadzone)
        float targetDYaw = Math.abs(effectiveYawDiff) < deadzone
                ? 0.0f
                : MathHelper.clamp(effectiveYawDiff * yawGain, -maxYaw, maxYaw);
        float targetDPitch = Math.abs(pitchDiff) < (movingFast ? 1.2f : 0.6f)
                ? 0.0f
                : MathHelper.clamp(pitchDiff * pitchGain, -maxPitch, maxPitch);

        if (targetDYaw == 0.0f && targetDPitch == 0.0f && movingFast && restTicksLeft == 0) {
            restTicksLeft = Math.min(7, Math.max(1, HumanStyle.samplePauseTicks() / 2));
        }

        // Slightly varied low-pass inertia smoothing + learned acceleration clamp for natural human feel
        float yawBlend = 0.36f + rng.nextFloat() * 0.09f;
        float pitchBlend = 0.31f + rng.nextFloat() * 0.09f;
        float dYaw = MathHelper.lerp(yawBlend, lastAppliedDYaw, targetDYaw);
        float dPitch = MathHelper.lerp(pitchBlend, lastAppliedDPitch, targetDPitch);

        dYaw = MathHelper.clamp(dYaw, lastAppliedDYaw - maxYawAccel, lastAppliedDYaw + maxYawAccel);
        dPitch = MathHelper.clamp(dPitch, lastAppliedDPitch - maxPitchAccel, lastAppliedDPitch + maxPitchAccel);

        // Allow subtle overshoot bias to pass through cleanly without forcing an exact snap to 0.0 every tick
        if (glanceOffsetYaw == 0.0f && Math.abs(dYaw) > Math.abs(yawDiff)) dYaw = yawDiff;
        if (Math.abs(dPitch) > Math.abs(pitchDiff)) dPitch = pitchDiff;

        dYaw = MathHelper.clamp(dYaw, -maxYaw, maxYaw);
        dPitch = MathHelper.clamp(dPitch, -maxPitch, maxPitch);

        // Big turns replay the player's own flick instead of the smooth glide
        // The flick only shapes big turns and never exceeds the speed and acceleration limits
        if (Math.abs(effectiveYawDiff) > 45.0f) {
            float flick = FLICK.step(effectiveYawDiff);
            if (!Float.isNaN(flick)) {
                flick = MathHelper.clamp(flick, -maxYaw, maxYaw);
                dYaw = MathHelper.clamp(flick, lastAppliedDYaw - maxYawAccel, lastAppliedDYaw + maxYawAccel);
            }
        } else {
            FLICK.reset();
        }

        // Quantize to player's real Minecraft mouse sensitivity GCD
        float gcd = mouseGcd(client);
        if (gcd > 0.0001f) {
            dYaw = Math.round(dYaw / gcd) * gcd;
            dPitch = Math.round(dPitch / gcd) * gcd;
        }

        lastAppliedDYaw = dYaw;
        lastAppliedDPitch = dPitch;

        if (dYaw != 0.0f || dPitch != 0.0f) {
            player.setYaw(player.getYaw() + dYaw);
            float curPitch = player.getPitch();
            float nextPitch = MathHelper.clamp(curPitch + dPitch, -89.0f, 89.0f);
            // Forbid pushing pitch upward into the ceiling during pathing/avoidance
            if (nextPitch < minPitch && dPitch < 0.0f) {
                nextPitch = curPitch < minPitch ? curPitch : minPitch;
            }
            player.setPitch(nextPitch);
        }

        lastCommandedYaw = player.getYaw();
        lastCommandedPitch = player.getPitch();
        hasCommandedAngles = true;

        return Math.abs(yawDiff) < 38.0f;
    }

    /**
     * Checks obstacle ahead along moveDir using both raycast and block AABB collisions
     * at foot level and head/chest level.
     * @return 0 = clear, 1 = 1-block step (jumpable), 2 = wall >= 2 blocks (must steer/strafe)
     */
    private static int classifyObstacle(World world, ClientPlayerEntity player, Vec3d moveDir) {
        double reach = 1.1;
        double py = player.getY();
        Vec3d footStart = new Vec3d(player.getX(), py + 0.35, player.getZ());
        Vec3d headStart = new Vec3d(player.getX(), py + 1.35, player.getZ());
        Vec3d topStart = new Vec3d(player.getX(), py + 2.05, player.getZ());

        boolean footHit = isBlockedAhead(world, player, footStart, moveDir, reach, py + 0.05, py + 0.98);
        if (!footHit) {
            // Check chest/head overhang and fences/walls sticking up from below
            boolean headHit = isBlockedAhead(world, player, headStart, moveDir, reach, py + 1.02, py + 1.80);
            return headHit ? 2 : 0;
        }

        // Verify whether the collision actually fits under a normal 1-block jump (fences/walls are 1.5 blocks tall)
        boolean chestHit = isBlockedAhead(world, player, headStart, moveDir, reach, py + 1.02, py + 1.85);
        boolean jumpHeadroomHit = isBlockedAhead(world, player, topStart, moveDir, reach, py + 1.85, py + 2.55);
        return (!chestHit && !jumpHeadroomHit) ? 1 : 2;
    }

    private static boolean isBlockedAhead(World world, ClientPlayerEntity player, Vec3d start, Vec3d dir,
                                          double dist, double minY, double maxY) {
        Vec3d end = start.add(dir.multiply(dist));
        BlockHitResult hit = world.raycast(new RaycastContext(
                start, end, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player));
        if (hit.getType() == HitResult.Type.BLOCK) {
            return true;
        }
        // Sweep player-width AABBs along the path (near + far) and scan one block lower
        // so fences, walls, iron bars, glass panes, stairs, slabs & trapdoors are reliably caught.
        double[] steps = {0.48, 0.88};
        BlockPos.Mutable bp = new BlockPos.Mutable();
        for (double step : steps) {
            Vec3d probe = start.add(dir.multiply(step));
            Box body = new Box(probe.x - 0.31, minY, probe.z - 0.31, probe.x + 0.31, maxY, probe.z + 0.31);
            int y0 = MathHelper.floor(body.minY) - 1; // fences/walls extend 0.5 blocks above their pos
            int y1 = MathHelper.floor(body.maxY);
            int x0 = MathHelper.floor(body.minX);
            int x1 = MathHelper.floor(body.maxX);
            int z0 = MathHelper.floor(body.minZ);
            int z1 = MathHelper.floor(body.maxZ);
            for (int by = y0; by <= y1; by++) {
                for (int bx = x0; bx <= x1; bx++) {
                    for (int bz = z0; bz <= z1; bz++) {
                        BlockState state = world.getBlockState(bp.set(bx, by, bz));
                        if (state.isAir()) continue;
                        for (Box part : state.getCollisionShape(world, bp).getBoundingBoxes()) {
                            if (part.offset(bx, by, bz).intersects(body)) {
                                return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * Scans multiple candidate angles around the player and picks the clearest passable direction
     * (checking fences/partial blocks with AABB sweeps) that also progresses toward the active goal.
     * @return {bestAngleDeg, bestClearance}
     */
    private static double[] pickBestEscapeDirection(World world, ClientPlayerEntity player, Vec3d moveDir, Vec3d goalDir) {
        double[] candidateAngles = {-90.0, -60.0, -35.0, 35.0, 60.0, 90.0};
        Vec3d start = new Vec3d(player.getX(), player.getY() + 1.0, player.getZ());
        double bestScore = -Double.MAX_VALUE;
        double bestAngle = 45.0;
        double bestClear = 0.0;

        for (double deg : candidateAngles) {
            double rad = Math.toRadians(deg);
            double cos = Math.cos(rad);
            double sin = Math.sin(rad);
            Vec3d testDir = new Vec3d(moveDir.x * cos - moveDir.z * sin, 0.0, moveDir.x * sin + moveDir.z * cos);
            Vec3d end = start.add(testDir.multiply(4.0));
            BlockHitResult hit = world.raycast(new RaycastContext(
                    start, end, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player));
            double clearance = hit.getType() == HitResult.Type.MISS ? 4.0 : start.distanceTo(hit.getPos());
            // Penalize directions immediately blocked by fences/walls/partial blocks
            int obs = classifyObstacle(world, player, testDir);
            if (obs >= 2) {
                clearance = Math.min(clearance, 0.7);
            } else if (obs == 1) {
                clearance *= 0.75;
            }
            double goalAlign = testDir.x * goalDir.x + testDir.z * goalDir.z;
            double score = clearance * 1.1 + goalAlign * 1.6;
            if (score > bestScore) {
                bestScore = score;
                bestAngle = deg;
                bestClear = clearance;
            }
        }
        return new double[]{bestAngle, bestClear};
    }

    private static Vec3d horizontalLookVec(float yawDeg) {
        double rad = Math.toRadians(yawDeg);
        return new Vec3d(-Math.sin(rad), 0.0, Math.cos(rad));
    }

    private static float mouseGcd(MinecraftClient client) {
        double sens = client.options.getMouseSensitivity().getValue();
        double f = sens * 0.6 + 0.2;
        return (float) (f * f * f * 1.2);
    }

    private static void resetStuckState() {
        stuckTicks = 0;
        wallTicks = 0;
        wrongWayTicks = 0;
        noGoalProgressTicks = 0;
        bestGoalDist = Double.MAX_VALUE;
        recoveryTicksLeft = 0;
        recoveryBackTicks = 0;
        recoveryYawBias = 0.0f;
        hasLastPos = false;
    }

    static void stop(MinecraftClient client) {
        if (driving) {
            releaseAll(client);
            driving = false;
            burstTicksLeft = 0;
            restTicksLeft = 0;
            strafeTicks = 0;
            pauseTicks = 0;
            wTapTicks = 0;
            glanceOffsetYaw = 0.0f;
            glanceTicksLeft = 0;
            lastAppliedDYaw = 0.0f;
            lastAppliedDPitch = 0.0f;
            hasCommandedAngles = false;
            manualSteerCooldownTicks = 0;
            cruisePitchHoldTicks = 0;
            smoothedTargetVec = null;
            segmentBlendTicks = 0;
            resetStuckState();
            trackedGoal = null;
            activeOpenTarget = null;
            activeOpenStopDist = 3.0;
            recoveryAttempts = 0;
        }
    }

    private static void releaseMoveKeys(MinecraftClient client) {
        if (client == null || client.options == null) return;
        client.options.forwardKey.setPressed(false);
        client.options.backKey.setPressed(false);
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
