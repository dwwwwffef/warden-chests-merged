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
 *  - Authentic replay of recorded yaw/pitch velocity distributions, pauses & micro-corrections
 *  - p90-p95 per-tick turn-speed clamp (no instant snaps, no sluggish gliding)
 *  - Collision raycast/AABB checks + stuck detector + multi-stage wall/corner recovery
 *  - Strict launch lock until training == 100% AND validation accuracy >= 99%
 */
final class HumanWalker {
    private static final double STUCK_SPEED_THRESHOLD = 0.045;
    private static final int STUCK_TRIGGER_TICKS = 10; // ~0.5 sec (0.4 - 0.6s window)
    private static final int MAX_RECOVERY_ATTEMPTS = 3;

    private static boolean driving;
    private static int yieldTicks;
    private static int pauseTicks;
    private static int wTapTicks;
    private static int strafeTicks;
    private static int strafeDir;
    private static int jumpCooldown;

    // Profile-driven camera state (discrete adjustments + real pause runs)
    private static int burstTicksLeft;
    private static int restTicksLeft;
    private static float glanceOffsetYaw;
    private static int glanceTicksLeft;

    // Collision & stuck recovery state
    private static double lastTickX;
    private static double lastTickZ;
    private static boolean hasLastPos;
    private static int stuckTicks;
    private static int recoveryTicksLeft;
    private static int recoveryBackTicks;
    private static int recoveryStrafeDir;
    private static float recoveryYawBias;
    private static int recoveryAttempts;
    private static BlockPos trackedGoal;
    private static Vec3d lastProgressAnchor;
    private static boolean baseGoalSkipped;

    // HUD lock notification badge state
    private static String lockedNoticeText = "";
    private static long lockedNoticeUntilMs;

    private HumanWalker() {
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

    /** Toggles auto-walk only if BOTH 100% training AND >=99% validation pass. */
    static boolean trySetEnabled(MinecraftClient client, boolean enabled) {
        if (enabled && !HumanStyle.isWalkUnlocked()) {
            ChestConfig.get().autoWalk = false;
            ChestConfig.save();
            stop(client);
            notifyLocked(client);
            return false;
        }
        ChestConfig.get().autoWalk = enabled;
        ChestConfig.save();
        if (!enabled) {
            stop(client);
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
        updateGoalTracking(player, goal);

        List<BlockPos> path = PathFinder.path(goal);
        if (path.isEmpty()) {
            stop(client);
            return;
        }
        double dist = player.getEyePos().distanceTo(next.centre());
        if (dist <= 3.0) {
            releaseMoveKeys(client);
            driving = true;
            resetStuckState();
            lookHuman(client, player, next.centre(), false);
            return;
        }
        walkAlongPath(client, path, true, world, goal, true);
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
        updateGoalTracking(player, target);
        Vec3d center = Vec3d.ofCenter(target);
        if (player.squaredDistanceTo(center) <= 9.0) {
            stop(client);
            lookHuman(client, player, center, false);
            return true;
        }
        List<BlockPos> path = PathFinder.path(target);
        if (!path.isEmpty()) {
            walkAlongPath(client, path, false, null, target, false);
        } else {
            driveTowards(client, center, false, false, null, target, false);
        }
        return false;
    }

    private static void updateGoalTracking(ClientPlayerEntity player, BlockPos goal) {
        if (trackedGoal == null || !trackedGoal.equals(goal)) {
            trackedGoal = goal;
            recoveryAttempts = 0;
            stuckTicks = 0;
            recoveryTicksLeft = 0;
            recoveryBackTicks = 0;
            lastProgressAnchor = new Vec3d(player.getX(), player.getY(), player.getZ());
        } else if (lastProgressAnchor != null) {
            double moved = Math.hypot(player.getX() - lastProgressAnchor.x, player.getZ() - lastProgressAnchor.z);
            if (moved > 3.5) {
                lastProgressAnchor = new Vec3d(player.getX(), player.getY(), player.getZ());
                recoveryAttempts = 0;
            }
        }
    }

    private static void walkAlongPath(MinecraftClient client, List<BlockPos> path, boolean allowSprint,
                                      String world, BlockPos goal, boolean cityRoute) {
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
        driveTowards(client, targetVec, allowSprint && bestSq > 1.5, trailJump || stepUp, world, goal, cityRoute);
    }

    private static void driveTowards(MinecraftClient client, Vec3d targetVec, boolean wantSprint, boolean needJump,
                                     String world, BlockPos goal, boolean cityRoute) {
        ClientPlayerEntity player = client.player;
        World level = client.world;
        HumanStyle.Profile s = HumanStyle.get();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        if (yieldTicks > 0) {
            yieldTicks--;
            driving = false;
            hasLastPos = false;
            return;
        }
        if (client.options.backKey.isPressed() && !driving) {
            yieldTicks = 12;
            return;
        }

        driving = true;
        if (jumpCooldown > 0) jumpCooldown--;

        // Measure actual horizontal progress since last tick (stuck detection)
        double curX = player.getX();
        double curZ = player.getZ();
        double horizSpeed = hasLastPos ? Math.hypot(curX - lastTickX, curZ - lastTickZ) : 1.0;
        lastTickX = curX;
        lastTickZ = curZ;
        hasLastPos = true;

        // Proactive collision check along movement vector (foot & head level)
        Vec3d toTarget = new Vec3d(targetVec.x - curX, 0.0, targetVec.z - curZ);
        Vec3d moveDir = toTarget.lengthSquared() > 1.0e-4 ? toTarget.normalize() : horizontalLookVec(player.getYaw());
        int obstacleAhead = level != null ? classifyObstacle(level, player, moveDir) : 0;

        // Update stuck detector whenever we are trying to move forward
        boolean tryingToMove = client.options.forwardKey.isPressed() || recoveryTicksLeft > 0;
        if (tryingToMove && pauseTicks <= 0) {
            if (horizSpeed < STUCK_SPEED_THRESHOLD || (player.horizontalCollision && obstacleAhead >= 2)) {
                stuckTicks++;
            } else {
                stuckTicks = Math.max(0, stuckTicks - 2);
            }
        }

        // Trigger stuck recovery or skip unreachable waypoint after repeated stalls
        if (stuckTicks >= STUCK_TRIGGER_TICKS && recoveryTicksLeft <= 0 && level != null) {
            recoveryAttempts++;
            stuckTicks = 0;

            if (recoveryAttempts >= MAX_RECOVERY_ATTEMPTS) {
                recoveryAttempts = 0;
                if (cityRoute && world != null && goal != null) {
                    Route.skip(world, goal, System.currentTimeMillis() + 60_000L);
                    Route.update(client, world);
                    if (player != null) {
                        player.sendMessage(Text.literal("§e[Warden] §fОбход тупика — пересчёт маршрута"), true);
                    }
                    releaseMoveKeys(client);
                    return;
                } else {
                    baseGoalSkipped = true;
                    releaseMoveKeys(client);
                    return;
                }
            }

            // Pick the freer side (left vs right) using raycast + AABB clearance
            double leftClear = measureSideClearance(level, player, moveDir, -1);
            double rightClear = measureSideClearance(level, player, moveDir, 1);
            recoveryStrafeDir = leftClear >= rightClear ? -1 : 1;

            if (obstacleAhead == 1 && recoveryAttempts == 1) {
                // 1-block obstacle -> jump cleanly over it
                client.options.jumpKey.setPressed(true);
                jumpCooldown = 8;
                recoveryTicksLeft = 8;
                recoveryBackTicks = 0;
                recoveryYawBias = 0.0f;
            } else if (recoveryAttempts == 1) {
                // Wall >= 2 blocks -> strafe toward open side + angle correction
                recoveryTicksLeft = 12;
                recoveryBackTicks = 0;
                recoveryYawBias = recoveryStrafeDir * (28.0f + rng.nextFloat() * 14.0f);
            } else {
                // Repeated stall -> brief step back + wider angle around the corner
                recoveryTicksLeft = 18;
                recoveryBackTicks = 6;
                recoveryYawBias = recoveryStrafeDir * (48.0f + rng.nextFloat() * 18.0f);
            }
        }

        // Execute active stuck-recovery maneuver
        if (recoveryTicksLeft > 0) {
            recoveryTicksLeft--;
            Vec3d steerTarget = targetVec;
            float baseYaw = (float) Math.toDegrees(Math.atan2(-(targetVec.x - curX), targetVec.z - curZ));
            float steerYaw = baseYaw + recoveryYawBias;
            Vec3d steerDir = horizontalLookVec(steerYaw);
            steerTarget = player.getEyePos().add(steerDir.multiply(4.0));
            lookHuman(client, player, steerTarget, false);

            if (recoveryBackTicks > 0) {
                recoveryBackTicks--;
                client.options.forwardKey.setPressed(false);
                client.options.backKey.setPressed(true);
                client.options.sprintKey.setPressed(false);
            } else {
                client.options.backKey.setPressed(false);
                client.options.forwardKey.setPressed(true);
                client.options.sprintKey.setPressed(false);
            }
            client.options.leftKey.setPressed(recoveryStrafeDir < 0);
            client.options.rightKey.setPressed(recoveryStrafeDir > 0);
            if (obstacleAhead == 1 && player.isOnGround() && jumpCooldown <= 0) {
                client.options.jumpKey.setPressed(true);
                jumpCooldown = 10;
            } else if (obstacleAhead == 0) {
                client.options.jumpKey.setPressed(false);
            }
            if (recoveryTicksLeft == 0) {
                client.options.backKey.setPressed(false);
                recoveryYawBias = 0.0f;
            }
            return;
        }
        client.options.backKey.setPressed(false);

        // Brief human hesitation / micro-pause (only when not blocked by an obstacle)
        if (pauseTicks > 0) {
            pauseTicks--;
            client.options.forwardKey.setPressed(false);
            client.options.sprintKey.setPressed(false);
            return;
        }
        if (wantSprint && obstacleAhead == 0 && rng.nextDouble() < s.pauseChance * 0.16) {
            pauseTicks = Math.min(5, Math.max(1, HumanStyle.samplePauseTicks() / 2));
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
            client.options.sprintKey.setPressed(wantSprint && straight && obstacleAhead < 2
                    && player.getHungerManager().getFoodLevel() > 6);
            if (wantSprint && straight && rng.nextDouble() < s.wTapChance * 0.16) {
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
            if (obstacleAhead == 0 && rng.nextDouble() < s.strafeWeaveRate * 0.08) {
                strafeDir = rng.nextBoolean() ? -1 : 1;
                strafeTicks = 2 + rng.nextInt(5);
            }
        }

        boolean autoStepJump = obstacleAhead == 1 && player.isOnGround() && jumpCooldown <= 0;
        boolean safeToSprintJump = wantSprint && obstacleAhead == 0 && player.isOnGround() && jumpCooldown <= 0
                && rng.nextDouble() < Math.max(0.03, Math.min(0.22, s.sprintJumpChance));
        if (needJump || autoStepJump || safeToSprintJump) {
            client.options.jumpKey.setPressed(true);
            jumpCooldown = autoStepJump
                    ? 8
                    : (int) Math.max(10, Math.min(40, s.avgJumpInterval * (0.65 + rng.nextDouble() * 0.7)));
        } else {
            client.options.jumpKey.setPressed(false);
        }
    }

    /**
     * Profile-driven camera controller:
     *  - Samples actual yaw/pitch speeds from recorded player distribution
     *  - Replays real pause run lengths & micro-correction snippets
     *  - Clamps every tick strictly to player's p90-p95 angular velocity (no snaps, no jelly smoothing)
     *  - Quantizes to Minecraft's mouse sensitivity GCD
     */
    private static boolean lookHuman(MinecraftClient client, ClientPlayerEntity player, Vec3d targetVec, boolean movingFast) {
        HumanStyle.Profile s = HumanStyle.get();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        Vec3d eye = player.getEyePos();
        double dx = targetVec.x - eye.x;
        double dz = targetVec.z - eye.z;
        double dy = targetVec.y - eye.y;
        double horiz = Math.hypot(dx, dz);

        // Occasional brief natural side-glance while running straight
        if (glanceTicksLeft > 0) {
            glanceTicksLeft--;
            if (glanceTicksLeft == 0) glanceOffsetYaw = 0.0f;
        } else if (movingFast && restTicksLeft > 0 && rng.nextDouble() < 0.006) {
            glanceOffsetYaw = (rng.nextBoolean() ? 1 : -1) * (10.0f + rng.nextFloat() * 14.0f);
            glanceTicksLeft = 6 + rng.nextInt(9);
        }

        float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz)) + glanceOffsetYaw;
        float desiredPitch = movingFast
                ? (float) MathHelper.clamp(s.cruisePitch + (rng.nextDouble() - 0.5) * s.cruisePitchSpread * 0.65, -20.0, 28.0)
                : (float) MathHelper.clamp(-Math.toDegrees(Math.atan2(dy, Math.max(0.2, horiz))), -45.0, 45.0);

        float yawDiff = MathHelper.wrapDegrees(targetYaw - player.getYaw());
        float pitchDiff = desiredPitch - player.getPitch();

        float maxYaw = HumanStyle.yawMaxPerTick();
        float maxPitch = HumanStyle.pitchMaxPerTick();

        float dYaw = 0.0f;
        float dPitch = 0.0f;

        if (burstTicksLeft > 0) {
            // Pull step speed directly from recorded distribution instead of a fixed lerp constant
            float sampledYaw = HumanStyle.sampleYawSpeed(Math.abs(yawDiff));
            float sampledPitch = HumanStyle.samplePitchSpeed(Math.abs(pitchDiff));

            dYaw = Math.copySign(Math.min(Math.abs(yawDiff), sampledYaw), yawDiff);
            dPitch = Math.copySign(Math.min(Math.abs(pitchDiff), sampledPitch), pitchDiff);

            // Tiny recorded micro-correction on small residual errors
            if (Math.abs(yawDiff) < 8.0f && rng.nextDouble() < 0.25) {
                float[] corr = HumanStyle.sampleMicroCorrection();
                if (corr != null) {
                    dYaw += corr[0] * 0.45f;
                    dPitch += corr[1] * 0.45f;
                }
            }

            burstTicksLeft--;
            if (burstTicksLeft == 0 || Math.abs(yawDiff) <= Math.max(1.5f, s.deadzoneYawDeg * 0.35)) {
                burstTicksLeft = 0;
                restTicksLeft = HumanStyle.samplePauseTicks();
            }
        } else {
            double deadzone = MathHelper.clamp(s.deadzoneYawDeg, 2.5, 9.0);
            boolean urgentTurn = Math.abs(yawDiff) > 20.0f;
            if (restTicksLeft > 0 && !urgentTurn) {
                restTicksLeft--;
                // Replay real recorded straight-line drift or micro-correction during hold intervals
                if (rng.nextDouble() < 0.30) {
                    float[] snippet = rng.nextDouble() < 0.35
                            ? HumanStyle.sampleMicroCorrection()
                            : HumanStyle.sampleStraightDrift();
                    if (snippet != null) {
                        dYaw = snippet[0] * 0.75f;
                        dPitch = snippet[1] * 0.75f;
                    }
                }
            } else if (Math.abs(yawDiff) > deadzone || Math.abs(pitchDiff) > 7.5f) {
                // Start a short adjustment burst scaled naturally to angle error & sampled turn speed
                float estSpeed = Math.max(2.5f, HumanStyle.sampleYawSpeed(Math.abs(yawDiff)));
                burstTicksLeft = MathHelper.clamp((int) Math.ceil(Math.abs(yawDiff) / estSpeed) + 1, 2, 7);
                float sampledYaw = HumanStyle.sampleYawSpeed(Math.abs(yawDiff));
                float sampledPitch = HumanStyle.samplePitchSpeed(Math.abs(pitchDiff));
                dYaw = Math.copySign(Math.min(Math.abs(yawDiff), sampledYaw), yawDiff);
                dPitch = Math.copySign(Math.min(Math.abs(pitchDiff), sampledPitch), pitchDiff);
            }
        }

        // Strict p90-p95 clamp per tick — eliminates both violent snaps and sluggish gliding
        dYaw = MathHelper.clamp(dYaw, -maxYaw, maxYaw);
        dPitch = MathHelper.clamp(dPitch, -maxPitch, maxPitch);

        // Quantize to player's real Minecraft mouse sensitivity GCD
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

    /**
     * Checks obstacle ahead along moveDir using both raycast and block AABB collisions
     * at foot level and head/chest level.
     * @return 0 = clear, 1 = 1-block step (jumpable), 2 = wall >= 2 blocks (must steer/strafe)
     */
    private static int classifyObstacle(World world, ClientPlayerEntity player, Vec3d moveDir) {
        double reach = 1.05;
        Vec3d footStart = new Vec3d(player.getX(), player.getY() + 0.35, player.getZ());
        Vec3d headStart = new Vec3d(player.getX(), player.getY() + 1.35, player.getZ());
        Vec3d topStart = new Vec3d(player.getX(), player.getY() + 2.05, player.getZ());

        boolean footHit = isBlockedAhead(world, player, footStart, moveDir, reach, player.getY() + 0.05, player.getY() + 0.95);
        if (!footHit) {
            // Still check chest/head overhang collision
            boolean headHit = isBlockedAhead(world, player, headStart, moveDir, reach, player.getY() + 1.05, player.getY() + 1.78);
            return headHit ? 2 : 0;
        }

        boolean chestHit = isBlockedAhead(world, player, headStart, moveDir, reach, player.getY() + 1.05, player.getY() + 1.85);
        boolean jumpHeadroomHit = isBlockedAhead(world, player, topStart, moveDir, reach, player.getY() + 1.85, player.getY() + 2.55);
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
        // Check AABB overlap directly at probe point so thin blocks / corners / fences are caught reliably
        Vec3d probe = start.add(dir.multiply(0.72));
        Box body = new Box(probe.x - 0.28, minY, probe.z - 0.28, probe.x + 0.28, maxY, probe.z + 0.28);
        BlockPos.Mutable bp = new BlockPos.Mutable();
        for (int by = MathHelper.floor(body.minY); by <= MathHelper.floor(body.maxY); by++) {
            for (int bx = MathHelper.floor(body.minX); bx <= MathHelper.floor(body.maxX); bx++) {
                for (int bz = MathHelper.floor(body.minZ); bz <= MathHelper.floor(body.maxZ); bz++) {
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
        return false;
    }

    /** Estimates open distance on left (-1) or right (+1) side to pick the best escape direction. */
    private static double measureSideClearance(World world, ClientPlayerEntity player, Vec3d moveDir, int side) {
        // Rotate moveDir by +/- 65 degrees to check corner escape clearance
        double angle = side * Math.toRadians(65.0);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        Vec3d testDir = new Vec3d(moveDir.x * cos - moveDir.z * sin, 0.0, moveDir.x * sin + moveDir.z * cos);
        Vec3d start = new Vec3d(player.getX(), player.getY() + 1.0, player.getZ());
        Vec3d end = start.add(testDir.multiply(3.5));
        BlockHitResult hit = world.raycast(new RaycastContext(
                start, end, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player));
        if (hit.getType() == HitResult.Type.MISS) {
            return 3.5;
        }
        return start.distanceTo(hit.getPos());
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
            resetStuckState();
            trackedGoal = null;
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
