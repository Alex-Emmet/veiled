package net.methanium.veiled.infrastructure.acoustic.access;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Predicate;

final class PortalRepairQueue<K> {
    private final List<K> audit;
    private final LinkedHashSet<K> dirty = new LinkedHashSet<>();
    private int cursor;

    PortalRepairQueue(List<K> units) { audit = List.copyOf(units); }

    void changed(K unit) { dirty.add(unit); }
    void unavailable(K unit) { dirty.remove(unit); }
    void changedAll() { dirty.addAll(audit); }
    void clear() { dirty.clear(); }
    int pending() { return dirty.size(); }

    int advance(int allowance, int auditAllowance, Predicate<K> repair) {
        if (allowance < 0 || auditAllowance < 0) throw new IllegalArgumentException("Negative portal repair allowance");
        for (int count = 0; count < Math.min(auditAllowance, audit.size()); count++) {
            dirty.add(audit.get(cursor));
            cursor = (cursor + 1) % audit.size();
        }
        int work = Math.min(allowance, dirty.size());
        int processed = 0;
        for (int count = 0; count < work && !dirty.isEmpty(); count++) {
            K unit = dirty.iterator().next();
            dirty.remove(unit);
            boolean complete = repair.test(unit);
            processed++;
            if (complete) dirty.remove(unit);
            else dirty.add(unit);
        }
        return processed;
    }
}
