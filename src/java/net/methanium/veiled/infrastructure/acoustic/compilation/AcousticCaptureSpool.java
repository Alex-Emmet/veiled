package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.map.validation.MapOpticalPaletteValidator;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.CaptureCredits;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicBoolean;

final class AcousticCaptureSpool {
    static final int BATCH_SECTIONS = 16;
    static final int CELLS = 4096;
    static final int RECORD_BYTES = Long.BYTES + CELLS * Integer.BYTES;

    static final long BATCH_BYTES = RECORD_BYTES + BATCH_SECTIONS * (CELLS * (long) Long.BYTES + 4096L);
    private long queuedNanos, encodingNanos, blockingWriteNanos, bytesWritten;
    private long encodingStarted = -1, encodingFinished;
    private String encodingWorker = "";

    record Section(long key, AcousticSectionSnapshot snapshot) {}

    private final Executor worker;
    private CompletableFuture<Void> written = CompletableFuture.completedFuture(null);
    private final CompletableFuture<Void> retired = new CompletableFuture<>();
    private final AtomicBoolean retirementStarted = new AtomicBoolean();
    private FileChannel file;
    private PackageScratch scratch;
    private long count;
    private long previous;
    private CapturedAcousticSections source;
    private MapOpticalPaletteValidator opticalPalette;

    AcousticCaptureSpool(Executor worker) {
        this.worker = worker;
    }

    void useOpticalPalette(MapOpticalPaletteValidator collector) {
        if (count != 0 || !ready()) throw new IllegalStateException("Acoustic capture already started");
        opticalPalette = collector;
    }

    MapOpticalPaletteValidator.Report opticalReport() {
        return opticalPalette == null ? null : opticalPalette.report();
    }

    boolean ready() {
        if (!written.isDone()) return false;
        written.join();
        return true;
    }

    void submit(List<Section> sections, CaptureCredits.Reservation reservation) {
        if (sections.isEmpty()) {
            reservation.close();
            return;
        }
        if (sections.size() > BATCH_SECTIONS || !ready() || source != null || retirementStarted.get())
            throw new IllegalStateException("Acoustic capture spool cannot accept this batch");

        var batch = List.copyOf(sections);
        var completion = new CompletableFuture<Void>();
        written = completion;
        long submitted = System.nanoTime();
        try {
            worker.execute(() -> {
                long start = System.nanoTime();
                if (encodingStarted < 0) encodingStarted = start;
                encodingWorker = Thread.currentThread().getName();
                queuedNanos += start - submitted;
                Throwable failure = null;
                try (reservation) {
                    if (!retirementStarted.get()) append(batch);
                } catch (Throwable error) {
                    failure = error;
                } finally {
                    encodingFinished = System.nanoTime();
                    encodingNanos += encodingFinished - start;
                }
                if (failure == null) completion.complete(null);
                else completion.completeExceptionally(failure);
            });
        } catch (RuntimeException rejected) {
            reservation.close();
            completion.completeExceptionally(rejected);
            throw rejected;
        }
    }

    CapturedAcousticSections seal() {
        if (!ready() || source != null || retirementStarted.get()) throw new IllegalStateException("Acoustic capture spool is unavailable");
        source = new CapturedAcousticSections(file, count);
        return source;
    }

    private void append(List<Section> sections) throws IOException {
        if (file == null) {
            var directory = Path.of(System.getProperty("java.io.tmpdir"));
            scratch = PackageScratch.track(directory);
            file = open(directory);
        }
        var bytes = ByteBuffer.allocate(RECORD_BYTES);
        for (var section : sections) {
            if (count != 0 && CapturedAcousticSections.compare(previous, section.key()) >= 0)
                throw new IOException("Acoustic capture sections are not unique and ordered");
            bytes.clear().putLong(section.key());
            if (opticalPalette != null) {
                long key = section.key();
                opticalPalette.beginSection(SectionPos.x(key) << 4, SectionPos.y(key) << 4, SectionPos.z(key) << 4);
            }
            section.snapshot().forEachState((x, y, z, state) -> {
                int id = Block.BLOCK_STATE_REGISTRY.getId(state);
                if (id < 0) throw new IllegalArgumentException("Unregistered block state in acoustic capture");
                bytes.putInt(id);
                if (opticalPalette != null) opticalPalette.accept(x, y, z, state);
            });
            bytes.flip();
            if (opticalPalette != null) opticalPalette.finishSection(bytes.asReadOnlyBuffer());
            long started = System.nanoTime();
            try {
                scratch.requireRemaining(RECORD_BYTES);
                while (bytes.hasRemaining()) file.write(bytes);
                scratch.wrote(RECORD_BYTES);
            } finally {
                blockingWriteNanos += System.nanoTime() - started;
            }
            previous = section.key();
            count++;
            bytesWritten += RECORD_BYTES;
        }
    }

    void traceEncoding(net.methanium.veiled.infrastructure.world.preparation.PreparationTrace trace) {
        trace.encoding(encodingStarted, encodingFinished, queuedNanos, encodingNanos, blockingWriteNanos, count, bytesWritten, encodingWorker);
    }

    private static FileChannel open(Path directory) throws IOException {
        var path = directory.resolve("veiled-acoustic-capture-" + UUID.randomUUID() + ".tmp");
        return FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.READ, StandardOpenOption.WRITE,
            StandardOpenOption.DELETE_ON_CLOSE);
    }

    CompletableFuture<Void> retireAsync() {
        if (retirementStarted.compareAndSet(false, true)) {
            written.whenComplete((ignored, failure) -> {
                try {
                    worker.execute(this::delete);
                } catch (RuntimeException rejected) {
                    ForkJoinPool.commonPool().execute(this::delete);
                }
            });
        }
        return retired;
    }

    CompletableFuture<Void> retireOnWorker() {
        if (retirementStarted.compareAndSet(false, true)) delete();
        return retired;
    }

    private void delete() {
        try (var reservation = scratch) {
            if (source != null) source.close();
            else if (file != null) file.close();
        } catch (IOException | RuntimeException failure) {
            retired.completeExceptionally(failure);
            return;
        }
        retired.complete(null);
    }
}
