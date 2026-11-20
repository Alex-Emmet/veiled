package net.methanium.veiled.debug.client;

import java.util.LinkedHashMap;

/** Bounded monotonic budgets for expensive evidence. Occurrences count before admission. */
public final class IncidentAdmission {
    private static final int FINGERPRINT_CAPACITY = 128;
    private static final long COOLDOWN_NANOS = 60_000_000_000L;
    private static final long EXPIRY_NANOS = 600_000_000_000L;
    private static final int CAPACITY = 8;
    private static final long REFILL_NANOS = COOLDOWN_NANOS / CAPACITY;
    private final LinkedHashMap<Object, Long> lastAccepted = new LinkedHashMap<>();
    private int tokens = CAPACITY;
    private long refillNanos;
    private boolean anchored;
    private long occurrences, suppressedRepeats, suppressedBudget;

    public synchronized boolean acquire(Object fingerprint, long now) {
        occurrences++;
        if (!anchored) { refillNanos = now; anchored = true; }
        long elapsed = now - refillNanos;
        if (elapsed >= REFILL_NANOS) {
            long refilled = elapsed / REFILL_NANOS;
            tokens = (int) Math.min(CAPACITY, tokens + refilled);
            refillNanos += refilled * REFILL_NANOS;
        }
        lastAccepted.entrySet().removeIf(entry -> now - entry.getValue() >= EXPIRY_NANOS);
        Long previous = lastAccepted.get(fingerprint);
        if (previous != null && now - previous < COOLDOWN_NANOS) {
            suppressedRepeats++;
            return false;
        }
        if (tokens == 0) {
            suppressedBudget++;
            return false;
        }
        tokens--;
        if (lastAccepted.size() == FINGERPRINT_CAPACITY && previous == null) {
            lastAccepted.remove(lastAccepted.keySet().iterator().next());
        }
        lastAccepted.put(fingerprint, now);
        return true;
    }

    public synchronized long occurrences() { return occurrences; }
    public synchronized long suppressed() { return suppressedRepeats + suppressedBudget; }

    public synchronized long suppressedRepeats() { return suppressedRepeats; }
    public synchronized long suppressedBudget() { return suppressedBudget; }

    /** Only fixed enums, exception class and normalized stack frames participate. */
    public static long fingerprint(DiagnosticFailurePoint point, Throwable failure) {
        long result = 31L * point.ordinal() + failure.getClass().getName().hashCode();
        StackTraceElement[] frames = failure.getStackTrace();
        for (int i = 0; i < Math.min(8, frames.length); i++) {
            result = 31 * result + frames[i].getClassName().hashCode();
            result = 31 * result + frames[i].getMethodName().hashCode();
        }
        return result;
    }
}
