package net.methanium.veiled.position;

public final class PositionTransition {
    private final long graceEndTick;
    private final long pullEndTick;

    public PositionTransition(
        long graceEndTick,
        long pullEndTick
    ) {
        this.graceEndTick =
            graceEndTick;

        this.pullEndTick =
            pullEndTick;
    }

    public long graceEndTick() {
        return graceEndTick;
    }

    public long pullEndTick() {
        return pullEndTick;
    }
}