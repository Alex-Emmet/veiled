package net.methanium.veiled.client.performance;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Predicate;

public final class FairClientWorkQueue<K> {
    private final LinkedHashSet<K> ready = new LinkedHashSet<>();

    public void offer(K key) { ready.add(key); }
    public void retain(Set<K> active) { ready.retainAll(active); }
    public void remove(K key) { ready.remove(key); }
    public void clear() { ready.clear(); }

    public void advance(WorkSlice slice, Predicate<K> advanceOne) {
        while (!ready.isEmpty() && slice.tryAcquire()) {
            K key = ready.removeFirst();
            if (!advanceOne.test(key)) ready.addLast(key);
        }
    }
}
