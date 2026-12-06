package net.methanium.veiled.client.atmosphere.scene;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.SeedChanges;
import net.minecraft.core.SectionPos;
import org.joml.Vector3i;

final class OpticalChangeFootprint {
    static final int CAPACITY = 8;

    static final class Snapshot {
        private final SeedChanges bounds;
        private final boolean complete;
        private final long[] sections;

        private Snapshot(SeedChanges bounds, boolean complete, LongOpenHashSet sections) {
            this.bounds = bounds;
            this.complete = complete;
            this.sections = sections.toLongArray();
        }

        SeedChanges bounds() { return bounds; }
        int size() { return complete ? sections.length : -1; }

        Vector3i section(int index) {
            if (index >= sections.length) return new Vector3i();
            long key = sections[index];
            return new Vector3i(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key));
        }
    }

    private final LongOpenHashSet sections = new LongOpenHashSet(CAPACITY);
    private SeedChanges bounds;
    private boolean overflow, invalidated;

    void add(long section) {
        if (invalidated || sections.contains(section)) return;
        bounds = SeedChanges.include(bounds, section);
        if (sections.size() < CAPACITY) sections.add(section);
        else overflow = true;
    }

    void invalidate() {
        clear();
        invalidated = true;
    }

    void addBounds(SeedChanges changed) {
        if (invalidated) return;

        bounds = changed.union(bounds);
        overflow = true;
    }

    Snapshot publish() {
        var result = new Snapshot(bounds, !overflow && !invalidated, sections);
        clear();
        return result;
    }

    private void clear() {
        sections.clear();
        bounds = null;
        overflow = invalidated = false;
    }
}
