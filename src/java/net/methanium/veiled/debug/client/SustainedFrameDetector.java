package net.methanium.veiled.debug.client;

/** Uses known pacing budgets rather than teaching a slow workload to be its own baseline. */
public final class SustainedFrameDetector {
    public enum State { HEALTHY, DEGRADED }
    private final long minimumFrames, minimumActiveNanos;
    private final double affectedFraction, excessFraction;
    private final int requiredWindows;
    private int slowWindows, healthyWindows;
    private State state = State.HEALTHY;

    public SustainedFrameDetector(long minimumFrames, long minimumActiveNanos,
            double affectedFraction, double excessFraction, int requiredWindows) {
        if (minimumFrames < 1 || minimumActiveNanos < 1 || requiredWindows < 1
                || !Double.isFinite(affectedFraction) || affectedFraction <= 0 || affectedFraction > 1
                || !Double.isFinite(excessFraction) || excessFraction <= 0)
            throw new IllegalArgumentException("Invalid sustained-frame policy");
        this.minimumFrames = minimumFrames;
        this.minimumActiveNanos = minimumActiveNanos;
        this.affectedFraction = affectedFraction;
        this.excessFraction = excessFraction;
        this.requiredWindows = requiredWindows;
    }

    public State update(FrameWindowAccumulator.Window window) {
        if (window.budgetedFrames() < minimumFrames || window.budgetedNanos() < minimumActiveNanos) {
            slowWindows = healthyWindows = 0;
            return state;
        }
        boolean slow = (double) window.overBudgetFrames() / window.budgetedFrames() >= affectedFraction
            && (double) window.excessBudgetNanos() / window.budgetedNanos() >= excessFraction;
        if (slow) {
            healthyWindows = 0;
            slowWindows = Math.min(requiredWindows, slowWindows + 1);
            if (slowWindows == requiredWindows) state = State.DEGRADED;
        } else {
            slowWindows = 0;
            healthyWindows = Math.min(requiredWindows, healthyWindows + 1);
            if (healthyWindows == requiredWindows) state = State.HEALTHY;
        }
        return state;
    }
}
