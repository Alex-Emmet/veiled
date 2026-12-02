package net.methanium.veiled.game.session.ending;

import java.util.Objects;

public final class MatchEndState {
    private MatchEndPresentation plan;
    private MatchEndSchedule schedule;
    private long startedTick;
    private boolean terminationAdmitted;

    public MatchEndPresentation plan() { return plan; }
    public MatchEndSchedule schedule() { return schedule; }
    public long startedTick() { return startedTick; }
    public boolean terminationAdmitted() { return terminationAdmitted; }
    public void admitTermination() { terminationAdmitted = true; }

    public long prepareFallback(long minimumTicks, net.methanium.veiled.config.model.MatchEndTiming timing, long tick) {
        if (schedule != null || plan != null) throw new IllegalStateException("Match-end fallback already prepared");
        if (terminationAdmitted) return 0;
        startedTick = tick;
        try {
            var fallback = MatchEndSchedule.create(minimumTicks, timing.resultHoldTicks(), timing.titleLeadTicks(),
                timing.entryGapTicks(), timing.finalHoldTicks(), 0);
            if (fallback.durationTicks() < Long.MAX_VALUE - tick) {
                schedule = fallback;
                return fallback.durationTicks();
            }
        } catch (ArithmeticException | IllegalArgumentException invalid) {
            // An invalid presentation duration must never become an open-ended phase.
        }
        return minimumTicks >= 0 && minimumTicks < Long.MAX_VALUE - tick ? minimumTicks : 0;
    }

    public void install(MatchEndPresentation plan, MatchEndSchedule schedule, long startedTick) {
        if (this.plan != null || terminationAdmitted) throw new IllegalStateException("Match-end plan cannot be installed");
        this.plan = Objects.requireNonNull(plan);
        this.schedule = Objects.requireNonNull(schedule);
        this.startedTick = startedTick;
    }
}
