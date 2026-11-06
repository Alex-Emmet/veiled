package net.methanium.veiled.item;

public final class ItemThrowTuning {
    public static final int MAX_STAGES = 6;
    public static final int TICKS_PER_STAGE = 10;

    private ItemThrowTuning() {}

    public static int stageForTicks(long ticks) {
        return Math.min(MAX_STAGES, 1 + (int) (Math.max(0L, ticks) / TICKS_PER_STAGE));
    }
}
