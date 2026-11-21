package net.methanium.veiled.client.history;

import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;

public final class HistoryRetrySchedule {
    public enum State { IDLE, WAITING, COOLDOWN, TERMINAL }
    public enum Due { NONE, RESEND, DISCARD_ATTEMPT, RESTART }

    private final LongSupplier clock;
    private final int maximumSends;
    private final long responseNanos;
    private final long busyNanos;
    private final long cooldownNanos;
    private State state = State.IDLE;
    private int sends;
    private long deadline;

    public HistoryRetrySchedule(
            LongSupplier clock,
            int maximumSends,
            Duration responseTimeout,
            Duration busyDelay,
            Duration cooldown) {
        this.clock = Objects.requireNonNull(clock);
        if (maximumSends <= 0) {
            throw new IllegalArgumentException("Positive send limit required");
        }
        this.maximumSends = maximumSends;
        this.responseNanos = positive(responseTimeout);
        this.busyNanos = positive(busyDelay);
        this.cooldownNanos = positive(cooldown);
    }

    public State state() {
        return state;
    }

    public void pageSent() {
        sends = 1;
        state = State.WAITING;
        deadline = clock.getAsLong() + responseNanos;
    }

    public void busy() {
        if (state == State.WAITING) {
            deadline = clock.getAsLong() + busyNanos;
        }
    }

    public void cooldown() {
        state = State.COOLDOWN;
        deadline = clock.getAsLong() + cooldownNanos;
    }

    public void terminal() {
        state = State.TERMINAL;
    }

    public void cancel() {
        state = State.IDLE;
        sends = 0;
    }

    public Due poll() {
        if (state == State.IDLE || state == State.TERMINAL
                || clock.getAsLong() - deadline < 0) {
            return Due.NONE;
        }
        if (state == State.COOLDOWN) {
            state = State.IDLE;
            sends = 0;
            return Due.RESTART;
        }
        if (sends >= maximumSends) {
            cooldown();
            return Due.DISCARD_ATTEMPT;
        }
        sends++;
        deadline = clock.getAsLong() + responseNanos;
        return Due.RESEND;
    }

    private static long positive(Duration value) {
        long nanos = Objects.requireNonNull(value).toNanos();
        if (nanos <= 0) {
            throw new IllegalArgumentException("Positive duration required");
        }
        return nanos;
    }
}
