package net.methanium.veiled.game;

public final class PhaseController {
    private MatchPhase phase;
    private long startTick;
    private long endTick;

    public void begin(
        MatchPhase phase,
        long currentTick,
        long duration
    ) {
        this.phase = phase;
        this.startTick =
            currentTick;
        this.endTick =
            currentTick + duration;
    }

    public MatchPhase phase() {
        return phase;
    }

    public void beginOpenEnded(MatchPhase phase, long currentTick) {
        this.phase = phase;
        this.startTick = currentTick;
        this.endTick = Long.MAX_VALUE;
    }

    public boolean expired(
        long currentTick
    ) {
        return currentTick
            >= endTick;
    }

    public long remaining(
        long currentTick
    ) {
        return Math.max(
            0,
            endTick - currentTick
        );
    }
}
