package net.methanium.veiled.infrastructure.acoustic.compilation;

import java.util.Map;
import java.util.LinkedHashMap;

/** One prior detached capture, bounded independently of the topology cache. */
public final class SectionSnapshotCache {
    private LinkedHashMap<Long, AcousticSectionSnapshot> sections = new LinkedHashMap<>(16, .75f, true);
    private int maximumSections;
    private GeometryRevision revision;
    private final String metricOwner = java.util.UUID.randomUUID().toString();
    public SectionSnapshotCache(int maximumSections) {
        if (maximumSections <= 0) throw new IllegalArgumentException("Section cache limit must be positive");
        this.maximumSections = maximumSections;
    }
    private boolean compatible(GeometryRevision next, DirtySectionTracker dirty) {
        return revision != null && !dirty.allDirty() && revision.area().equals(next.area()) && revision.bounds().equals(next.bounds());
    }

    public Map<Long, AcousticSectionSnapshot> reusable(GeometryRevision next, DirtySectionTracker dirty) {
        return compatible(next, dirty) ? Map.copyOf(sections) : Map.of();
    }

    AcousticSectionSnapshot reusable(GeometryRevision next, DirtySectionTracker dirty, long key) {
        return compatible(next, dirty) && !dirty.isDirty(key) ? sections.get(key) : null;
    }

    public Capture beginCapture(GeometryRevision next) { return new Capture(next, maximumSections); }

    public final class Capture {
        private final GeometryRevision next;
        private final int limit;
        private LinkedHashMap<Long, AcousticSectionSnapshot> retained = new LinkedHashMap<>(16, .75f, true);

        private Capture(GeometryRevision next, int limit) {
            this.next = next;
            this.limit = limit;
        }

        public void retain(long key, AcousticSectionSnapshot snapshot) {
            if (retained.size() < limit) retained.put(key, snapshot);
        }

        public boolean install() {
            if (maximumSections != limit) {
                retained = null;
                return false;
            }
            int previousSize = sections.size();
            sections = retained;
            retained = null;
            revision = next;
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.GEOMETRY_CACHE_EVICTED_SECTIONS,
                Math.max(0, previousSize - sections.size()));
            reportRetained();
            return true;
        }
    }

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
}
