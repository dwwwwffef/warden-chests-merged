package wardenchests;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * How the player turns to a chest and where he stands to open it, learned from manual openings
 * and replayed with variations. A chest is opened after half a second with the crosshair on it.
 */
final class ChestAim {
    private static final int HOVER_TICKS = 10; // 0.5 s
    private static final int HISTORY = 40;
    private static final float MAX_YAW = 8.0f;
    private static final float MAX_PITCH = 4.0f;
    private static final Gson GSON = new Gson();

    private static final class Data {
        List<float[][]> turns = new ArrayList<>();
        Map<String, List<float[]>> stands = new HashMap<>();
    }

    private static Data data = new Data();
    private static final List<float[]> RECENT = new ArrayList<>(); // {dYaw, dPitch} of the last ticks
    private static float lastYaw;
    private static float lastPitch;
    private static boolean hasLast;

    // Replay state
    private static BlockPos turningTo;
    private static float[] progress; // share of the turn done after each tick
    private static int tick;
    private static long lastStepMs;
    private static int hover;

    private ChestAim() {
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("warden_chest_aim.json");
    }

    static void load() {
        try {
            if (Files.exists(file())) {
                Data loaded = GSON.fromJson(Files.readString(file(), StandardCharsets.UTF_8),
                        new TypeToken<Data>() { }.getType());
                if (loaded != null && loaded.turns != null && loaded.stands != null) {
                    data = loaded;
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[warden_chests] Cannot read chest aim: " + e);
        }
    }

    private static void save() {
        String json = GSON.toJson(data);
        new Thread(() -> {
            synchronized (GSON) {
                try {
                    Files.writeString(file(), json, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    System.err.println("[warden_chests] Cannot save chest aim: " + e);
                }
            }
        }, "warden-aim-save").start();
    }

    /** Remembers the camera movement of the last two seconds while the player controls it. */
    static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.currentScreen != null || HumanWalker.isDriving() || Loot.isTurning()
                || AutoActions.isBusy()) {
            hasLast = false;
            if (client.currentScreen == null) {
                RECENT.clear();
            }
            return;
        }
        if (hasLast) {
            RECENT.add(new float[] {MathHelper.wrapDegrees(player.getYaw() - lastYaw),
                    player.getPitch() - lastPitch});
            while (RECENT.size() > HISTORY) {
                RECENT.remove(0);
            }
        }
        lastYaw = player.getYaw();
        lastPitch = player.getPitch();
        hasLast = true;
    }

    /** The player has just opened this chest by hand: keep the turn that led to it and the spot. */
    static void record(ClientPlayerEntity player, BlockPos pos, String world) {
        int end = RECENT.size();
        while (end > 0 && still(RECENT.get(end - 1))) {
            end--;
        }
        int start = end;
        int quiet = 0;
        while (start > 0 && quiet < 4) {
            start--;
            quiet = still(RECENT.get(start)) ? quiet + 1 : 0;
        }
        while (start < end && still(RECENT.get(start))) {
            start++;
        }
        float sum = 0;
        for (int i = start; i < end; i++) {
            sum += length(RECENT.get(i));
        }
        if (end - start >= 2 && sum >= 8.0f) {
            data.turns.add(RECENT.subList(start, end).toArray(new float[0][]));
            while (data.turns.size() > 400) {
                data.turns.remove(0);
            }
        }
        RECENT.clear();
        if (!world.endsWith("#?")) {
            List<float[]> stands = data.stands.computeIfAbsent(key(world, pos), k -> new ArrayList<>());
            stands.add(new float[] {(float) (player.getX() - pos.getX() - 0.5),
                    (float) (player.getY() - pos.getY()), (float) (player.getZ() - pos.getZ() - 0.5)});
            while (stands.size() > 12) {
                stands.remove(0);
            }
        }
        save();
    }

    private static boolean still(float[] d) {
        return length(d) < 0.4f;
    }

    private static float length(float[] d) {
        return (float) Math.hypot(d[0], d[1]);
    }

    private static String key(String world, BlockPos pos) {
        return world + "@" + ChestConfig.spot(pos.getX(), pos.getY(), pos.getZ());
    }

    /**
     * A new spot to open this chest from: between two remembered ones, slightly shifted. Only spots
     * with floor, room and a free view of the chest count, so it never tries through a wall.
     * Null when the chest was never opened by hand or no spot fits.
     */
    static Vec3d stand(World world, String worldKey, BlockPos pos) {
        List<float[]> stands = data.stands.get(key(worldKey, pos));
        if (world == null || stands == null || stands.isEmpty()) {
            return null;
        }
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        Vec3d centre = Vec3d.ofCenter(pos);
        for (int i = 0; i < 16; i++) {
            float[] a = stands.get(rng.nextInt(stands.size()));
            float[] b = stands.get(rng.nextInt(stands.size()));
            double t = rng.nextDouble() * 0.6;
            Vec3d spot = new Vec3d(pos.getX() + 0.5 + MathHelper.lerp(t, a[0], b[0]) + rng.nextDouble(-0.3, 0.3),
                    pos.getY() + a[1],
                    pos.getZ() + 0.5 + MathHelper.lerp(t, a[2], b[2]) + rng.nextDouble(-0.3, 0.3));
            BlockPos feet = BlockPos.ofFloored(spot.x, spot.y + 0.05, spot.z);
            Vec3d eye = spot.add(0, 1.62, 0);
            if (!world.getBlockState(feet.down()).getCollisionShape(world, feet.down()).isEmpty()
                    && world.getBlockState(feet.up()).getCollisionShape(world, feet.up()).isEmpty()
                    && eye.distanceTo(centre) <= 3.8 && PathFinder.sees(eye, pos)) {
                return spot;
            }
        }
        return null;
    }

    static void reset() {
        turningTo = null;
        hover = 0;
    }

    /**
     * One tick of turning towards the chest the way the player does. Returns the hit to use once
     * the crosshair has rested on the chest for half a second, otherwise null.
     */
    static BlockHitResult aim(ClientPlayerEntity player, BlockPos pos, Vec3d point, boolean turn) {
        long now = System.currentTimeMillis();
        boolean restart = !pos.equals(turningTo) || now - lastStepMs > 250;
        lastStepMs = now;
        Vec3d to = point.subtract(player.getEyePos());
        float dy = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(-to.x, to.z)) - player.getYaw());
        float dp = (float) -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z))) - player.getPitch();
        if (restart) {
            turningTo = pos;
            hover = 0;
            tick = 0;
            progress = profile((float) Math.hypot(dy, dp));
        }
        HitResult look = player.raycast(player.getBlockInteractionRange(), 1.0F, false);
        boolean onChest = look instanceof BlockHitResult hit && look.getType() == HitResult.Type.BLOCK
                && PathFinder.sameChest(hit.getBlockPos(), pos);
        hover = onChest ? hover + 1 : 0;
        if (turn && (Math.hypot(dy, dp) > 1.5)) {
            float share;
            if (tick < progress.length) {
                float before = tick == 0 ? 0 : progress[tick - 1];
                share = before >= 0.999f ? 1 : (progress[tick] - before) / (1 - before);
                tick++;
            } else {
                share = 0.2f; // finish what the speed limit left over
            }
            float yawStep = MathHelper.clamp(dy * share, -MAX_YAW, MAX_YAW);
            float pitchStep = MathHelper.clamp(dp * share, -MAX_PITCH, MAX_PITCH);
            double f = MinecraftClient.getInstance().options.getMouseSensitivity().getValue() * 0.6 + 0.2;
            float gcd = (float) (f * f * f * 1.2);
            player.setYaw(player.getYaw() + Math.round(yawStep / gcd) * gcd);
            player.setPitch(MathHelper.clamp(player.getPitch() + Math.round(pitchStep / gcd) * gcd, -89, 89));
        }
        if (hover < HOVER_TICKS) {
            return null;
        }
        hover = -20; // no second click right away
        return (BlockHitResult) look;
    }

    /** The speed curve of one of the player's own turns of a similar size. */
    private static float[] profile(float want) {
        List<float[][]> near = new ArrayList<>(data.turns);
        if (!near.isEmpty()) {
            near.sort(Comparator.comparingDouble(t -> Math.abs(total(t) - want)));
            float[][] turn = near.get(ThreadLocalRandom.current().nextInt(Math.min(6, near.size())));
            float total = total(turn);
            float done = 0;
            float[] result = new float[turn.length];
            for (int i = 0; i < turn.length; i++) {
                done += length(turn[i]);
                result[i] = done / total;
            }
            return result;
        }
        // Nothing learned yet: a gentle start and stop
        int ticks = 5 + (int) (want / 6);
        float[] result = new float[ticks];
        for (int i = 0; i < ticks; i++) {
            float t = (i + 1f) / ticks;
            result[i] = t * t * (3 - 2 * t);
        }
        return result;
    }

    private static float total(float[][] turn) {
        float sum = 0;
        for (float[] d : turn) {
            sum += length(d);
        }
        return sum;
    }
}
