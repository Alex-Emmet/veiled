package net.methanium.veiled.game.mechanics.action.eligibility;

public record InputEligibility(boolean allowed, Reason reason) {
    public enum Reason { AVAILABLE, UNAVAILABLE }

    public InputEligibility(boolean allowed) {
        this(allowed, allowed ? Reason.AVAILABLE : Reason.UNAVAILABLE);
    }
}
