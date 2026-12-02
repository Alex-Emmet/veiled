package net.methanium.veiled.game.session.random;

public final class TickMath {
    private TickMath() {}

    public static long deadline(long currentTick, long durationTicks) {
        if (durationTicks < 0) throw new IllegalArgumentException("Duration must not be negative");
        if (currentTick > Long.MAX_VALUE - durationTicks) return Long.MAX_VALUE;
        return currentTick + durationTicks;
    }
}
