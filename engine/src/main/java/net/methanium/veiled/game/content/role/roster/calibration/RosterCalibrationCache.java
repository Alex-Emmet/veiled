package net.methanium.veiled.game.content.role.roster.calibration;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.methanium.veiled.game.content.ContentCatalog;

public final class RosterCalibrationCache implements AutoCloseable {
    record Calibration(Map<String, Double> weights, RosterWeightCalibrator.Result result) {
        Calibration { weights = Map.copyOf(weights); }
    }
    private final ContentCatalog content;
    private final int capacity;
    private final LinkedHashMap<String, Calibration> entries = new LinkedHashMap<>(16, 0.75f, true);
    private boolean closed;

    public RosterCalibrationCache(ContentCatalog content, int capacity) {
        this.content = java.util.Objects.requireNonNull(content);
        if (capacity < 1) throw new IllegalArgumentException("capacity");
        this.capacity = capacity;
    }

    Calibration getOrCompute(ContentCatalog catalogue, String key, Supplier<Calibration> compute) {
        synchronized (this) {
            requireOpen(catalogue);
            var hit = key == null ? null : entries.get(key);
            if (hit != null) return hit;
        }
        var calculated = compute.get();
        synchronized (this) {
            requireOpen(catalogue);
            if (key == null) return calculated;
            var existing = entries.get(key);
            if (existing != null) return existing;
            entries.put(key, calculated);
            while (entries.size() > capacity) entries.remove(entries.keySet().iterator().next());
            return calculated;
        }
    }

    private void requireOpen(ContentCatalog catalogue) {
        if (closed) throw new IllegalStateException("Calibration cache closed");
        if (catalogue != content) throw new IllegalArgumentException("Calibration cache belongs to another catalogue");
    }

    @Override public synchronized void close() { closed = true; entries.clear(); }
}
