package net.methanium.veiled.client.recap.ending;

final class MatchEndReadProgress {
    private static final long MAX_FRAME_GAP = 250_000_000L;
    private static final long NANOS_PER_TICK = 50_000_000L;
    private boolean visible;
    private long since;
    private long lastRender;
    private long firstElapsed;

    void render(long elapsed, long now) {
        if (!visible || now - lastRender > MAX_FRAME_GAP) {
            visible = true;
            since = now;
            firstElapsed = elapsed;
        }
        lastRender = now;
    }

    boolean complete(long elapsed, long lastReveal, long duration, long now) {
        if (!visible || now - lastRender > MAX_FRAME_GAP || elapsed < duration) return false;
        long finalHold = duration - lastReveal;
        long visibleNanos = lastRender - since;
        long visibleTicks = visibleNanos == 0 ? 0 : 1 + visibleNanos / NANOS_PER_TICK;
        long observedTicks = duration - Math.max(lastReveal, firstElapsed);
        return Math.min(visibleTicks, observedTicks) >= finalHold;
    }

    void reset() {
        visible = false;
    }
}
