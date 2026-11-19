package net.methanium.veiled.client.recap;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Objects;

/** Persistent state for one visit, independent of screen initialization. */
public final class RecapVisitGate {
    public enum Page { SUMMARY, HISTORY }

    private final EnumMap<Page, Long> required = new EnumMap<>(Page.class);
    private final EnumMap<Page, Long> elapsed = new EnumMap<>(Page.class);
    private boolean automatic;
    private boolean sampled;
    private long lastSample;
    private Page lastPage;
    private boolean lastVisible;

    public RecapVisitGate(Duration summaryMinimum, Duration historyMinimum, boolean automatic) {
        required.put(Page.SUMMARY, nanos(summaryMinimum));
        required.put(Page.HISTORY, nanos(historyMinimum));
        for (Page page : Page.values()) elapsed.put(page, 0L);
        this.automatic = automatic;
    }

    private static long nanos(Duration duration) {
        Objects.requireNonNull(duration);
        if (duration.isNegative()) throw new IllegalArgumentException("Negative duration");
        return duration.toNanos();
    }

    public void observe(long nowNanos, Page page, boolean visible) {
        Objects.requireNonNull(page);
        if (sampled && lastVisible && visible && lastPage == page) {
            long delta = nowNanos - lastSample;
            if (delta > 0) elapsed.put(page, elapsed.get(page) + Math.min(delta, remainingNanos(page)));
        }
        lastSample = nowNanos;
        lastPage = page;
        lastVisible = visible;
        sampled = true;
    }

    public long remainingNanos(Page page) {
        return automatic ? Math.max(0, required.get(page) - elapsed.get(page)) : 0;
    }

    public boolean locked(Page page) { return remainingNanos(page) > 0; }

    public void creditSummary() {
        elapsed.put(Page.SUMMARY, required.get(Page.SUMMARY));
        sampled = false;
        lastVisible = false;
    }

    public void reopenFromEnvelope() { releaseForSystemTransition(); }

    public void releaseForSystemTransition() {
        automatic = false;
        sampled = false;
        lastVisible = false;
    }
}
