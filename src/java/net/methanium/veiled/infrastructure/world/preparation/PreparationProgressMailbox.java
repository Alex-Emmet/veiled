package net.methanium.veiled.infrastructure.world.preparation;

/** One startup operation owns this mailbox and its report sequence. */
public final class PreparationProgressMailbox {
    private final java.util.concurrent.atomic.AtomicLong sequence = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicReference<Report> pending = new java.util.concurrent.atomic.AtomicReference<>();
    private long drainedSequence;

    private record Report(long sequence, MatchPreparationProgress progress) {}

    public void report(MatchPreparationProgress progress) {
        var report = new Report(sequence.incrementAndGet(), progress);
        pending.accumulateAndGet(report, (previous, next) -> previous != null
            && (previous.sequence() > next.sequence() || previous.progress().stage().ordinal() > next.progress().stage().ordinal())
                ? previous : next);
    }

    public MatchPreparationProgress drain() {
        Report report = pending.getAndSet(null);
        if (report == null || report.sequence() <= drainedSequence) return null;
        drainedSequence = report.sequence();
        return report.progress();
    }
}
