package net.methanium.veiled.infrastructure.acoustic.compilation;

/** Lives with the editor binding and is released with its runtime. */
public final class GeometrySnapshotStore {
    public final DirtySectionTracker dirty = new DirtySectionTracker();
    public final SectionSnapshotCache snapshots;
    public GeometrySnapshotStore() { this(1024); }
    public GeometrySnapshotStore(int maximumSections) { snapshots = new SectionSnapshotCache(maximumSections); }
}
