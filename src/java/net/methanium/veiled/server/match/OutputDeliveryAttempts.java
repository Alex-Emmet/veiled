package net.methanium.veiled.server.match;

import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.runtime.RetryPolicy;

final class OutputDeliveryAttempts<K> {
    private record Failure(int count, long nextTick, long lastLogTick) {}

    private final Map<K, Failure> failures = new HashMap<>();

    boolean submit(K key, long tick, Runnable send) {
        var previous = failures.get(key);
        if (previous != null && tick < previous.nextTick()) return false;
        try {
            send.run();
        } catch (RuntimeException failure) {
            int count = previous == null ? 1 : previous.count() + (previous.count() < Integer.MAX_VALUE ? 1 : 0);
            long lastLogTick = previous == null ? tick : previous.lastLogTick();
            boolean log = RetryPolicy.shouldLog(count, tick, lastLogTick);
            failures.put(key, new Failure(count, tick + RetryPolicy.ancillaryDelay(count), log ? tick : lastLogTick));
            if (log) Veiled.LOGGER.warn("Match output remains pending for {}", key, failure);
            return false;
        }
        failures.remove(key);
        return true;
    }

    void forget(K key) { failures.remove(key); }
    void clear() { failures.clear(); }
}
