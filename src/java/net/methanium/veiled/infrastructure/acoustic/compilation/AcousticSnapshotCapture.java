package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;

import java.util.ArrayList;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.CaptureCredits;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationProgress.CaptureWait;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/** Copies whole palettes on the server thread rather than classifying live cells. */
public final class AcousticSnapshotCapture {
    public interface Columns {
        boolean ready(long chunk);
        void copied(long chunk);
    }

    private final ServerLevel level;
    private final AcousticSectionPlan.Cursor cursor;
    private final AcousticCaptureSpool spool;
    private final ArrayList<Long> encodedColumns = new ArrayList<>();
    private Columns columns;
    private CaptureCredits credits = new CaptureCredits(1, AcousticCaptureSpool.BATCH_BYTES);
    private CaptureWait waiting = CaptureWait.NONE;
    private long captureOperations;
    private long copied;
    private long reused;
    private final GeometrySnapshotStore store;
    private final GeometryRevision revision;
    private final SectionSnapshotCache.Capture cacheCapture;

    public AcousticSnapshotCapture(ServerLevel level, AcousticBounds bounds, PlayArea area) {
        this(level, bounds, area, ForkJoinPool.commonPool());
    }

    AcousticSnapshotCapture(ServerLevel level, AcousticBounds bounds, PlayArea area, Executor worker) {
        this.level = level;
        spool = new AcousticCaptureSpool(worker);
        cursor = new AcousticSectionPlan.Cursor(bounds, area);
        store = net.methanium.veiled.map.runtime.EditorWorldMutationTracker.geometry(level);
        revision = new GeometryRevision(area, new VerticalPlayBounds(bounds.minY(), bounds.maxY()),
            store == null ? 0 : store.dirty.revision());
        cacheCapture = store == null ? null : store.snapshots.beginCapture(revision);
    }

    void useCredits(CaptureCredits value) {
        credits = value;
    }

    void useColumns(Columns value) {
        columns = value;
    }

    public boolean step(AcousticCompilationBudget budget) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Section capture requires server thread");
        requireCurrentRevision();
        waiting = CaptureWait.NONE;
        if (!spool.ready()) {
            waiting = CaptureWait.CAPTURE_WRITER;
            return false;
        }
        for (long chunk : encodedColumns) columns.copied(chunk);
        encodedColumns.clear();
        if (cursor.complete()) return true;
        var reservation = credits.tryReserve();
        if (reservation == null) {
            waiting = CaptureWait.CAPTURE_CREDITS;
            return false;
        }
        var batch = new ArrayList<AcousticCaptureSpool.Section>(AcousticCaptureSpool.BATCH_SECTIONS);
        long start = System.nanoTime();
        long allowed = (budget.maxScanCells() + 4095L) / 4096L;
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_SECTION_CAPTURE)) {
            while (!cursor.complete() && batch.size() < AcousticCaptureSpool.BATCH_SECTIONS
                    && allowed-- > 0 && System.nanoTime() - start < budget.scanNanosPerTick()) {
                var key = cursor.peek();
                long chunkKey = key == null ? 0 : ChunkPos.pack(key.x(), key.z());
                if (key != null && columns != null && !columns.ready(chunkKey)) {
                    waiting = CaptureWait.CHUNK_LOAD;
                    break;
                }
                boolean last = cursor.lastInColumn();
                captureOperations++;
                cursor.advance(key);
                if (key == null) continue;
                int x = key.x(), y = key.y(), z = key.z();
                long packed = SectionPos.asLong(x, y, z);
                var snapshot = store == null ? null : store.snapshots.reusable(revision, store.dirty, packed);
                if (snapshot == null) {
                    var chunk = level.getChunkSource().getChunkNow(x, z);
                    if (chunk == null) throw new IllegalStateException("Acoustic chunk was not prepared: " + x + ", " + z);
                    var section = chunk.getSection(level.getSectionIndex(y << 4));
                    snapshot = new AcousticSectionSnapshot(section.getStates());
                    copied++;
                } else {
                    reused++;
                }
                batch.add(new AcousticCaptureSpool.Section(packed, snapshot));
                if (last && columns != null) encodedColumns.add(chunkKey);
                if (cacheCapture != null) cacheCapture.retain(packed, snapshot);
            }
            spool.submit(batch, reservation);
        } catch (RuntimeException | Error failure) {
            reservation.close();
            throw failure;
        }
        return cursor.complete() && encodedColumns.isEmpty() && spool.ready();
    }

    public CapturedAcousticSections finish() {
        if (!cursor.complete()) throw new IllegalStateException("Section capture is incomplete");
        requireCurrentRevision();
        var result = spool.seal();
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_CAPTURED_SECTIONS, copied);
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_REUSED_SECTIONS, reused);
        if (cacheCapture != null && cacheCapture.install()) store.dirty.markCapturedRevision();
        return result;
    }

    CaptureWait waiting() { return waiting; }
    long batchAllowance() { return credits.bytesPerBatch(); }
    void noteTickPressure() {
        if (waiting == CaptureWait.NONE) waiting = CaptureWait.TICK_HEADROOM;
    }

    AcousticCaptureSpool spool() { return spool; }

    void requireCurrentRevision() {
        if (store != null && store.dirty.revision() != revision.worldRevision())
            throw new IllegalStateException("World geometry changed during acoustic capture");
    }

    long captureOperations() { return captureOperations; }
    public long copiedSections() { return copied; }
    public long processedSections() { return cursor.processed(); }
    public long reusedSections() { return reused; }
    public long totalSections() { return cursor.totalSections(); }
}
