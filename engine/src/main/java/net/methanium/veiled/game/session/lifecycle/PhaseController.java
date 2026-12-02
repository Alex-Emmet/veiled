package net.methanium.veiled.game.session.lifecycle;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

public final class PhaseController {
    private final PhaseTransitionListener listener;
    private MatchPhase phase = MatchPhase.STARTING;
    private long startTick;
    private long endTick;
    private long transitionRevision;

    public PhaseController() { this((previous, next, tick) -> {}); }

    public PhaseController(PhaseTransitionListener listener) { this.listener = listener; }

    public void begin(
        MatchPhase phase,
        long currentTick,
        long duration
    ) {
        beginOccurrence(phase, currentTick, TickMath.deadline(currentTick, duration));
    }

    public MatchPhase phase() {
        return phase;
    }

    long transitionRevision() { return transitionRevision; }

    public long endTick() {
        return endTick;
    }

    public void extendDeadline(long additionalTicks) {
        if (additionalTicks <= 0 || endTick == Long.MAX_VALUE)
            throw new IllegalArgumentException("A positive extension needs a finite deadline");
        endTick = Math.addExact(endTick, additionalTicks);
    }

    public void beginOpenEnded(MatchPhase phase, long currentTick) {
        beginOccurrence(phase, currentTick, Long.MAX_VALUE);
    }

    private void beginOccurrence(MatchPhase phase, long currentTick, long deadline) {
        transitionRevision = Math.incrementExact(transitionRevision);
        MatchPhase previous = this.phase;
        this.phase = phase;
        this.startTick = currentTick;
        this.endTick = deadline;
        listener.transitioned(previous, phase, currentTick);
    }

    public void setDeadline(long tick, long duration) {
        startTick = tick;
        endTick = TickMath.deadline(tick, duration);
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
