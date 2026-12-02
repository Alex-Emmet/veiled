package net.methanium.veiled.client.recap;

import java.util.Objects;

/** Owns acknowledgement, not screen installation or transfer state. */
public final class RecapPresentationLease {
    public enum State { WAITING, PRESENTING, SUSPENDED, ACKNOWLEDGED, CANCELLED }
    private final RecapVisitGate gate;
    private State state = State.WAITING;
    private boolean returned, contentReady, terminalFailure;
    public RecapPresentationLease(RecapVisitGate gate) { this.gate = Objects.requireNonNull(gate); }
    public State state() { return state; }
    public RecapVisitGate gate() { return gate; }
    public boolean pending() { return state != State.ACKNOWLEDGED && state != State.CANCELLED; }
    public void returned() { returned = true; }
    public void contentReady() { contentReady = true; terminalFailure = false; }
    public void contentPending() { contentReady = false; terminalFailure = false; }
    public void terminalFailure() { terminalFailure = true; }
    public boolean shouldOpen(boolean destinationUsable) {
        return destinationUsable && returned && (contentReady || terminalFailure)
            && (state == State.WAITING || state == State.SUSPENDED);
    }
    public void opened(boolean destinationUsable) {
        if (!shouldOpen(destinationUsable)) throw new IllegalStateException("Presentation is not ready");
        state = State.PRESENTING;
    }
    public void suspended() { if (state == State.PRESENTING) state = State.SUSPENDED; }
    public void observe(long now, RecapVisitGate.Page page, boolean contentVisible) {
        gate.observe(now, page, state == State.PRESENTING && contentReady && !terminalFailure && contentVisible);
    }
    public boolean locked(RecapVisitGate.Page page) {
        return pending() && !terminalFailure && (!contentReady || gate.locked(page));
    }
    public boolean acknowledge(RecapVisitGate.Page page) {
        if (state != State.PRESENTING || locked(page)) return false;
        state = State.ACKNOWLEDGED;
        gate.releaseForSystemTransition();
        return true;
    }
    public void cancel() { state = State.CANCELLED; gate.releaseForSystemTransition(); }
}
