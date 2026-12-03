package net.methanium.veiled.infrastructure.acoustic.access;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Predicate;

final class PortalRepairQueue<K> {
    private final List<K> audit;
    private LinkedHashSet<K> dirty = new LinkedHashSet<>();
    private HashSet<K> unavailable = new HashSet<>();
    private int cursor;
    private int scan;

    PortalRepairQueue(List<K> units) {
        audit = List.copyOf(units);
        scan = audit.size();
    }

    void changed(K unit) {
        unavailable.remove(unit);
        dirty.add(unit);
    }

    void unavailable(K unit) {
        if (scan < audit.size()) unavailable.add(unit);
        dirty.remove(unit);
    }

    void changedAll() {
        clear();
        scan = 0;
    }

    void clear() {
        dirty = new LinkedHashSet<>();
        unavailable = new HashSet<>();
        scan = audit.size();
    }

    int pending() { return audit.size() - scan + dirty.size(); }

    int advance(int allowance, int auditAllowance, Predicate<K> repair) {
        return advance(allowance, auditAllowance, () -> true, repair);
    }

    int advance(int allowance, int auditAllowance, java.util.function.BooleanSupplier timeRemaining, Predicate<K> repair) {
        if (allowance < 0 || auditAllowance < 0) throw new IllegalArgumentException("Negative portal repair allowance");
        boolean sweeping = scan < audit.size();
        if (!sweeping) {
            for (int count = 0; count < Math.min(auditAllowance, audit.size()); count++) {
                dirty.add(audit.get(cursor));
                cursor = (cursor + 1) % audit.size();
            }
        }

        int work = Math.min(allowance, sweeping ? audit.size() - scan : dirty.size());
        int processed = 0;
        for (int count = 0; count < work && timeRemaining.getAsBoolean(); count++) {
            if (!sweeping && dirty.isEmpty()) break;
            K unit = sweeping ? audit.get(scan++) : dirty.iterator().next();
            if (sweeping && unavailable.remove(unit)) continue;
            attempt(unit, repair);
            processed++;
        }
        return processed;
    }

    private void attempt(K unit, Predicate<K> repair) {
        dirty.remove(unit);
        boolean complete = false;
        try { complete = repair.test(unit); }
        finally {
            if (complete) dirty.remove(unit);
            else dirty.add(unit);
        }
    }
}
