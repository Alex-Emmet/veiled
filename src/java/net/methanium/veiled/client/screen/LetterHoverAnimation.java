package net.methanium.veiled.client.screen;

final class LetterHoverAnimation {
    static final long DURATION_NANOS = 140_000_000L;

    private boolean initialized;
    private float from;
    private float target;
    private float value;
    private long startedNanos;

    float update(long nowNanos, boolean hovered) {
        if (!initialized) {
            initialized = true;
            startedNanos = nowNanos;
        }
        value = valueAt(nowNanos);
        float desired = hovered ? 1.0f : 0.0f;
        if (Float.compare(desired, target) != 0) {
            from = value;
            target = desired;
            startedNanos = nowNanos;
        }
        value = valueAt(nowNanos);
        return value;
    }

    float value() { return value; }

    private float valueAt(long nowNanos) {
        if (Float.compare(from, target) == 0) return target;
        double elapsed = nowNanos - startedNanos;
        float t = (float) Math.clamp(elapsed / DURATION_NANOS, 0.0, 1.0);
        float eased = t * t * (3.0f - 2.0f * t);
        return from + (target - from) * eased;
    }
}
