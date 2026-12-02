package net.methanium.veiled.server.lifecycle;

public record DrainOutcome(State state, String resource, String diagnostics) {
    public enum State { SETTLED, RETAINED_PENDING, FAILED }

    public static DrainOutcome settled(String resource) {
        return new DrainOutcome(State.SETTLED, resource, null);
    }

    public static DrainOutcome retained(String resource, String diagnostics) {
        return new DrainOutcome(State.RETAINED_PENDING, resource, diagnostics);
    }

    public static DrainOutcome failed(String resource, Throwable failure) {
        return new DrainOutcome(State.FAILED, resource, failure.toString());
    }

    public boolean isSettled() {
        return state == State.SETTLED;
    }
}
