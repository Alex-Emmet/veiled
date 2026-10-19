package net.methanium.veiled.acoustic;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;

/** Copies whole palettes on the server thread rather than classifying live cells. */
public final class AcousticSnapshotCapture {
    private final ServerLevel level;
    private final int minX, minY, minZ, sizeX, sizeY, sizeZ;
    private final Map<Long, AcousticSectionSnapshot> sections = new HashMap<>();
    private int next;

    public AcousticSnapshotCapture(ServerLevel level, AcousticGrid grid) {
        this.level = level;
        minX = grid.xAt(0) >> 4;
        minY = grid.yAt(0) >> 4;
        minZ = grid.zAt(0) >> 4;
        int last = grid.cellCount() - 1;
        sizeX = (grid.xAt(last) >> 4) - minX + 1;
        sizeY = (grid.yAt(last) >> 4) - minY + 1;
        sizeZ = (grid.zAt(last) >> 4) - minZ + 1;
    }

    public boolean step(AcousticCompilationBudget budget) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Section capture requires server thread");
        long start = System.nanoTime();
        int copied = 0;
        while (next < sizeX * sizeY * sizeZ && copied < budget.maxScanCells()
                && System.nanoTime() - start < budget.scanNanosPerTick()) {
            int x = minX + next % sizeX;
            int y = minY + next / sizeX % sizeY;
            int z = minZ + next / (sizeX * sizeY);
            var chunk = level.getChunk(x, z);
            var section = chunk.getSection(level.getSectionIndex(y << 4));
            sections.put(SectionPos.asLong(x, y, z), new AcousticSectionSnapshot(section.getStates()));
            next++;
            copied += 4096;
        }
        return next == sizeX * sizeY * sizeZ;
    }

    public Map<Long, AcousticSectionSnapshot> finish() { return Map.copyOf(sections); }
    public double progress() { return (double) next / (sizeX * sizeY * sizeZ); }
}
