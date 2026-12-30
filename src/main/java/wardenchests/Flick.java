package wardenchests;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Replays one of the player's recorded mouse flicks (yaw), tick by tick. */
final class Flick {
    /** Smaller errors are left to the soft correction of the caller. */
    static final float MIN_ANGLE = 8.0f;

    private float[] steps;
    private int index;
    private float scale;
    private float sign;
    private long lastTickMs;

    void reset() {
        steps = null;
    }

    /** Yaw step for this tick, or NaN when no flick is needed. */
    float step(float yawDiff) {
        long now = System.currentTimeMillis();
        if (now - lastTickMs > 250L) reset();
        lastTickMs = now;
        float left = Math.abs(yawDiff);
        if (steps != null && (index >= steps.length || Math.signum(yawDiff) != sign || left < 1.0f)) {
            reset();
        }
        if (steps == null) {
            if (left < MIN_ANGLE) return Float.NaN;
            start(yawDiff);
        }
        return sign * Math.min(left, steps[index++] * scale);
    }

    private void start(float yawDiff) {
        float want = Math.abs(yawDiff);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        List<float[]> close = new ArrayList<>();
        for (float[] f : HumanStyle.flicks()) {
            float total = total(f);
            if (total > want * 0.7f && total < want * 1.4f) close.add(f);
        }
        if (!close.isEmpty()) {
            steps = close.get(rng.nextInt(close.size()));
            scale = want / total(steps);
        } else {
            // Nothing similar recorded yet: short sharp flick (fast start, quick stop)
            steps = want < 45.0f ? new float[]{0.4f, 0.45f, 0.15f} : new float[]{0.25f, 0.38f, 0.25f, 0.12f};
            scale = want * (0.92f + rng.nextFloat() * 0.1f);
        }
        sign = Math.signum(yawDiff);
        index = 0;
    }

    private static float total(float[] f) {
        float sum = 0.0f;
        for (float v : f) sum += v;
        return sum;
    }
}
