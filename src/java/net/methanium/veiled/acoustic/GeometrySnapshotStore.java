package net.methanium.veiled.acoustic;

/** Lives with the editor binding and is released with its runtime. */
public final class GeometrySnapshotStore {
    public final DirtySectionTracker dirty = new DirtySectionTracker();
    public final SectionSnapshotCache snapshots = new SectionSnapshotCache();
}
