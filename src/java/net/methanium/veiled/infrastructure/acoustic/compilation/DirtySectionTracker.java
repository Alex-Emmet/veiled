package net.methanium.veiled.infrastructure.acoustic.compilation;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/** Server-thread mutation tracking. Unknown writes invalidate the entire captured revision. */
public final class DirtySectionTracker {
    private Set<Long> dirty = new HashSet<>();
    private boolean all = true;
    private long revision;
    public void blockChanged(BlockPos position) {
        revision++;
        if (all) return;
        int x = position.getX() >> 4, y = position.getY() >> 4, z = position.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++)
            dirty.add(SectionPos.asLong(x + dx, y + dy, z + dz));
    }
    public void blockEntityChanged(BlockPos position) { blockChanged(position); }
    public void invalidateAll() { revision++; all = true; dirty = new HashSet<>(); }
    public Set<Long> dirtySections() { return Set.copyOf(dirty); }
    boolean isDirty(long key) { return dirty.contains(key); }
    public boolean allDirty() { return all; }
    public long revision() { return revision; }
    /** Acknowledges physical capture, independently of publication commit or compiler success. */
    public void markCapturedRevision() { all = false; dirty = new HashSet<>(); }
}
