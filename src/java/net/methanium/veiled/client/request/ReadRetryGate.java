package net.methanium.veiled.client.request;

import java.time.Duration;

public final class ReadRetryGate {
    private final java.util.function.LongSupplier clock;
    private final long interval;
    private final long deadline;
    private long serial, next, expires;
    private boolean enabled, inFlight;

    public ReadRetryGate(Duration interval, Duration deadline) {
        this(interval, deadline, System::nanoTime);
    }

    public ReadRetryGate(Duration interval, Duration deadline, java.util.function.LongSupplier clock) {
        this.clock = java.util.Objects.requireNonNull(clock);
        this.interval = interval.toNanos();
        this.deadline = deadline.toNanos();
        if (this.interval <= 0 || this.deadline <= 0) throw new IllegalArgumentException("Positive duration required");
    }

    public void restart() { serial++; enabled = true; inFlight = false; next = clock.getAsLong(); }
    public void stop() { serial++; enabled = false; inFlight = false; }
    public boolean enabled() { return enabled; }
    public boolean due() { return enabled && !inFlight && clock.getAsLong() - next >= 0; }
    public long begin() {
        if (!due()) throw new IllegalStateException("Read is not due");
        inFlight = true; expires = clock.getAsLong() + deadline; return ++serial;
    }
    public boolean owns(long attempt) { return enabled && inFlight && serial == attempt; }
    public boolean expired(long attempt) { return owns(attempt) && clock.getAsLong() - expires >= 0; }
    public void retry(long attempt) { retry(attempt, Duration.ZERO); }
    public void retry(long attempt, Duration minimumDelay) {
        if (!owns(attempt)) return;
        inFlight = false; next = clock.getAsLong() + Math.max(interval, minimumDelay.toNanos());
    }
}
