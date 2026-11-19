package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;

/** Copies whole palettes on the server thread rather than classifying live cells. */
public final class AcousticSnapshotCapture {
    private final ServerLevel level;
    private final java.util.List<AcousticSectionPlan.Key> plan;
    private final Map<Long, AcousticSectionSnapshot> sections = new HashMap<>();
    private int next;
    private int copied;
    private int reused;
    private final GeometrySnapshotStore store;
    private final GeometryRevision revision;
    private final Map<Long, AcousticSectionSnapshot> previous;
    private final java.util.Set<Long> dirty;

    public AcousticSnapshotCapture(ServerLevel level, AcousticGrid grid, net.methanium.veiled.map.model.geometry.PlayArea area) {
        this.level = level;
        plan = AcousticSectionPlan.create(grid, area);
        store = net.methanium.veiled.map.runtime.EditorWorldMutationTracker.geometry(level);
        revision = new GeometryRevision(area, new net.methanium.veiled.map.model.geometry.VerticalPlayBounds(grid.yAt(0), grid.yAt(grid.cellCount() - 1)),
            store == null ? 0 : store.dirty.revision());
        previous = store == null ? Map.of() : store.snapshots.reusable(revision, store.dirty);
        dirty = store == null ? java.util.Set.of() : store.dirty.dirtySections();
    }

    public boolean step(AcousticCompilationBudget budget) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Section capture requires server thread");
        long start = System.nanoTime();
        long allowed = (budget.maxScanCells() + 4095L) / 4096L;
        int copied = 0;
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_SECTION_CAPTURE)) {
        while (next < plan.size() && copied < allowed
                && System.nanoTime() - start < budget.scanNanosPerTick()) {
            var key = plan.get(next);
            int x = key.x(), y = key.y(), z = key.z();
            long packed = SectionPos.asLong(x, y, z);
            var cached = previous.get(packed);
            if (cached != null && !dirty.contains(packed)) {
                store.snapshots.reused(packed);
                sections.put(packed, cached); next++; reused++; continue;
            }
            var chunk = level.getChunkSource().getChunkNow(x, z);
            if (chunk == null) throw new IllegalStateException("Acoustic chunk was not prepared: " + x + ", " + z);
            var section = chunk.getSection(level.getSectionIndex(y << 4));
            sections.put(SectionPos.asLong(x, y, z), new AcousticSectionSnapshot(section.getStates()));
            next++;
            copied++;
            this.copied++;
        }
        }
        return next == plan.size();
    }

    public Map<Long, AcousticSectionSnapshot> finish() {
        if (next != plan.size()) throw new IllegalStateException("Section capture is incomplete");
        var result = Map.copyOf(sections);
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_CAPTURED_SECTIONS, copied);
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_REUSED_SECTIONS, reused);
        if (store != null && store.dirty.revision() == revision.worldRevision()) {
            store.snapshots.replace(revision, result);
            store.dirty.markCapturedRevision();
        }
        return result;
    }
    public int copiedSections() { return copied; }
    public int processedSections() { return next; }
    public int reusedSections() { return reused; }
    public int totalSections() { return plan.size(); }
    public double progress() { return plan.isEmpty() ? 1 : (double) next / plan.size(); }
}
