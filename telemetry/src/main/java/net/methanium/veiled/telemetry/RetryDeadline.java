package net.methanium.veiled.telemetry;

import java.util.concurrent.TimeUnit;

record RetryDeadline(long dueNanos) {
    static final long MAX_DELAY_MILLIS = TimeUnit.DAYS.toMillis(7);

    static RetryDeadline afterMillis(long delay, long nowNanos) {
        if (delay < 0 || delay > MAX_DELAY_MILLIS) throw new IllegalArgumentException("Invalid retry duration");
        return new RetryDeadline(nowNanos + TimeUnit.MILLISECONDS.toNanos(delay));
    }

    static long remainingNanos(RetryDeadline deadline, long nowNanos) {
        return deadline == null ? 0 : Math.max(0, deadline.dueNanos - nowNanos);
    }

    long remainingMillis(long nowNanos) {
        long remaining = remainingNanos(this, nowNanos);
        return (remaining + 999_999L) / 1_000_000L;
    }

    static long legacyRemaining(long deadline, long now) {
        if (deadline < 0 || now < 0) throw new IllegalArgumentException("Invalid retry timestamp");
        return deadline <= now ? 0 : Math.min(MAX_DELAY_MILLIS, deadline - now);
    }

    static long restoreRemaining(long savedAt, long remaining, long now) {
        if (savedAt < 0 || remaining < 0 || remaining > MAX_DELAY_MILLIS || now < 0)
            throw new IllegalArgumentException("Invalid retry checkpoint");
        return now <= savedAt ? remaining : Math.max(0, remaining - (now - savedAt));
    }
}
