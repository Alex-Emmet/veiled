package net.methanium.veiled.acoustic;

import java.util.Map;

/** One prior detached capture, bounded independently of the topology cache. */
public final class SectionSnapshotCache {
    private Map<Long, AcousticSectionSnapshot> sections = Map.of();
    private GeometryRevision revision;
    public Map<Long, AcousticSectionSnapshot> reusable(GeometryRevision next, DirtySectionTracker dirty) {
        if (revision == null || dirty.allDirty() || !revision.area().equals(next.area()) || !revision.bounds().equals(next.bounds()))
            return Map.of();
        return sections;
    }
    public void replace(GeometryRevision next, Map<Long, AcousticSectionSnapshot> captured) {
        revision = next;
        sections = captured.size() <= 1024 ? Map.copyOf(captured) : Map.of();
    }
}
