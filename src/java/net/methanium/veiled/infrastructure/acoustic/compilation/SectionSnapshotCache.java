package net.methanium.veiled.infrastructure.acoustic.compilation;

import java.util.Map;
import java.util.LinkedHashMap;
import java.util.List;

/** One prior detached capture, bounded independently of the topology cache. */
public final class SectionSnapshotCache {
    private final LinkedHashMap<Long, AcousticSectionSnapshot> sections = new LinkedHashMap<>(16, .75f, true);
    private int maximumSections;
    private GeometryRevision revision;
    private final String metricOwner = java.util.UUID.randomUUID().toString();
    public SectionSnapshotCache(int maximumSections) {
        if (maximumSections <= 0) throw new IllegalArgumentException("Section cache limit must be positive");
        this.maximumSections = maximumSections;
    }
    public Map<Long, AcousticSectionSnapshot> reusable(GeometryRevision next, DirtySectionTracker dirty) {
        if (revision == null || dirty.allDirty() || !revision.area().equals(next.area()) || !revision.bounds().equals(next.bounds()))
            return Map.of();
        return Map.copyOf(sections);
    }
    public void reused(long key) { sections.get(key); }
    public int retainedSections() { return sections.size(); }
    public void clear() {
        sections.clear(); revision = null;
        reportRetained();
    }
    private void reportRetained() { net.methanium.veiled.debug.performance.PerformanceRegistry.shared.gauge(
        net.methanium.veiled.debug.performance.PerformanceGauge.GEOMETRY_CACHE_RETAINED_SECTIONS, metricOwner, sections.size()); }
    public void maximumSections(int value) {
        if (value <= 0) throw new IllegalArgumentException("Section cache limit must be positive");
        maximumSections = value;
        int evicted = 0;
        while (sections.size() > value) { sections.remove(sections.keySet().iterator().next()); evicted++; }
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.GEOMETRY_CACHE_EVICTED_SECTIONS, evicted);
        reportRetained();
    }
    public void replace(GeometryRevision next, Map<Long, AcousticSectionSnapshot> captured) {
        int previousSize = sections.size();
        if (revision == null || !revision.area().equals(next.area()) || !revision.bounds().equals(next.bounds())) sections.clear();
        for (long key : List.copyOf(sections.keySet())) {
            var updated = captured.get(key);
            if (updated == null) sections.remove(key);
            else sections.put(key, updated);
        }
        for (long key : captured.keySet().stream().sorted().toList()) {
            if (sections.size() >= maximumSections) break;
            sections.putIfAbsent(key, captured.get(key));
        }
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.GEOMETRY_CACHE_EVICTED_SECTIONS,
            Math.max(0, previousSize - sections.size()));
        revision = next;
        reportRetained();
    }
}
