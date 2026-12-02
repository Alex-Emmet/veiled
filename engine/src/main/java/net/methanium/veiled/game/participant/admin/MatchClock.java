package net.methanium.veiled.game.participant.admin;

public final class MatchClock {
    private boolean initialized;
    private boolean paused;
    private boolean activationHeld;
    private long serverSample;
    private long logicalTick;
    public void initialize(long tick) {
        initialize(tick, false);
    }

    public void initializeForActivation(long tick) {
        initialize(tick, true);
    }

    private void initialize(long tick, boolean holdActivation) {
        if (initialized) throw new IllegalStateException("Match clock already initialized");
        initialized = true;
        activationHeld = holdActivation;
        serverSample = logicalTick = tick;
    }
    public boolean initialized() { return initialized; }
    public long sample(long tick) {
        if (!initialized) throw new IllegalStateException("Match clock is not initialized");
        if (tick < serverSample) throw new IllegalArgumentException("Server clock moved backwards");
        long elapsed = Math.subtractExact(tick, serverSample);
        long next = paused || activationHeld ? logicalTick : Math.addExact(logicalTick, elapsed);
        serverSample = tick;
        return logicalTick = next;
    }

    public boolean activationHeld() { return activationHeld; }

    public void releaseActivation(long serverTick) {
        if (!activationHeld) throw new IllegalStateException("Activation hold is not owned");
        sample(serverTick);
        activationHeld = false;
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
    public long sampledServerTick() { return serverSample; }
    public boolean paused() { return paused; }
}
