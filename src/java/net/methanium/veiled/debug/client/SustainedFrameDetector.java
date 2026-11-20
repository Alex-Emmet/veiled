package net.methanium.veiled.debug.client;

/** Uses known pacing budgets rather than teaching a slow workload to be its own baseline. */
public final class SustainedFrameDetector {
    public enum State { UNKNOWN, HEALTHY, DEGRADED }
    public enum Evidence { INSUFFICIENT, WITHIN_BUDGET, OVER_BUDGET }
    public record Result(State state, Evidence evidence, boolean enteredDegraded) {
        public boolean canReportDegradation() { return state == State.DEGRADED && evidence == Evidence.OVER_BUDGET; }
    }
    private final long minimumFrames, minimumActiveNanos;
    private final double affectedFraction, excessFraction;
    private final int requiredWindows;
    private int slowWindows, healthyWindows;
    private State state = State.UNKNOWN;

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

    public void reset() {
        slowWindows = healthyWindows = 0;
        state = State.UNKNOWN;
    }

    public Result update(FrameWindowAccumulator.Window window) {
        if (window.budgetedFrames() < minimumFrames || window.budgetedNanos() < minimumActiveNanos) {
            reset();
            return new Result(state, Evidence.INSUFFICIENT, false);
        }
        State before = state;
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
        return new Result(state, slow ? Evidence.OVER_BUDGET : Evidence.WITHIN_BUDGET, before != State.DEGRADED && state == State.DEGRADED);
    }
}
