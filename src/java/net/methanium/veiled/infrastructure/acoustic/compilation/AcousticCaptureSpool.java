package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.minecraft.world.level.block.Block;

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
    static final int BATCH_SECTIONS = 8;
    static final int CELLS = 4096;
    static final int RECORD_BYTES = Long.BYTES + CELLS * Integer.BYTES;

    record Section(long key, AcousticSectionSnapshot snapshot) {}

    private final Executor worker;
    private CompletableFuture<Void> written = CompletableFuture.completedFuture(null);
    private final CompletableFuture<Void> retired = new CompletableFuture<>();
    private final AtomicBoolean retirementStarted = new AtomicBoolean();
    private FileChannel file;
    private long count;
    private long previous;
    private CapturedAcousticSections source;

    AcousticCaptureSpool(Executor worker) {
        this.worker = worker;
    }

    boolean ready() {
        if (!written.isDone()) return false;
        written.join();
        return true;
    }

    void submit(List<Section> sections) {
        if (sections.isEmpty()) return;
        if (sections.size() > BATCH_SECTIONS || !ready() || source != null || retirementStarted.get())
            throw new IllegalStateException("Acoustic capture spool cannot accept this batch");

        var batch = List.copyOf(sections);
        var completion = new CompletableFuture<Void>();
        written = completion;
        try {
            worker.execute(() -> {
                try {
                    if (!retirementStarted.get()) append(batch);
                    completion.complete(null);
                } catch (Throwable failure) {
                    completion.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException rejected) {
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
        if (file == null) file = open();
        var bytes = ByteBuffer.allocate(RECORD_BYTES);
        for (var section : sections) {
            if (count != 0 && CapturedAcousticSections.compare(previous, section.key()) >= 0)
                throw new IOException("Acoustic capture sections are not unique and ordered");
            bytes.clear().putLong(section.key());
            section.snapshot().forEachState((x, y, z, state) -> {
                int id = Block.BLOCK_STATE_REGISTRY.getId(state);
                if (id < 0) throw new IllegalArgumentException("Unregistered block state in acoustic capture");
                bytes.putInt(id);
            });
            bytes.flip();
            while (bytes.hasRemaining()) file.write(bytes);
            previous = section.key();
            count++;
        }
    }

    private static FileChannel open() throws IOException {
        var path = Path.of(System.getProperty("java.io.tmpdir"), "veiled-acoustic-capture-" + UUID.randomUUID() + ".tmp");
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
        try {
            if (source != null) source.close();
            else if (file != null) file.close();
            retired.complete(null);
        } catch (IOException | RuntimeException failure) {
            retired.completeExceptionally(failure);
        }
    }
}
