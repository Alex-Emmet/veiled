package net.methanium.veiled.game.participant.admin;

public final class MatchClock {
    private boolean initialized;
    private boolean paused;
    private long serverSample;
    private long logicalTick;
    public void initialize(long tick) {
        if (initialized) throw new IllegalStateException("Match clock already initialized");
        initialized = true;
        serverSample = logicalTick = tick;
    }
    public boolean initialized() { return initialized; }
    public long sample(long tick) {
        if (!initialized) throw new IllegalStateException("Match clock is not initialized");
        if (tick < serverSample) throw new IllegalArgumentException("Server clock moved backwards");
        long elapsed = Math.subtractExact(tick, serverSample);
        long next = paused ? logicalTick : Math.addExact(logicalTick, elapsed);
        serverSample = tick;
        return logicalTick = next;
    }
    public boolean pause(long tick) {
        sample(tick);
        if (paused) return false;
        paused = true;
        return true;
    }
    public boolean resume(long tick) {
        sample(tick);
        if (!paused) return false;
        paused = false;
        return true;
    }
    public long now() { return logicalTick; }
    public boolean paused() { return paused; }
}
