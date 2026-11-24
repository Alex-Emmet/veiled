package net.methanium.veiled.client.recap;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.recap.RecapArchivePagePayload;

final class ClientRecapPageReader {
    @FunctionalInterface
    interface RecordReader<T> { T read(InputStream bytes) throws IOException; }

    private static final WorldIoExecutor decoder = new WorldIoExecutor("Veiled-Recap-Page", 2);
    private volatile boolean closed;
    private Path spool;

    <T> WorldIoExecutor.Submission<Optional<T>> receive(RecapArchivePagePayload page, RecordReader<T> reader) {
        return decoder.submit(() -> decode(page, reader));
    }

    void close() {
        closed = true;
        Thread.ofVirtual().name("Veiled-Recap-Page-Release").start(this::removeSpool);
    }

    static CompletableFuture<Void> quiesce() {
        return decoder.drain();
    }

    private synchronized <T> Optional<T> decode(RecapArchivePagePayload page, RecordReader<T> reader) throws IOException {
        if (closed) throw new IOException("Recap page reader was closed");
        byte[] bytes = page.bytes();
        if (!PackageHashes.sha256(bytes).equals(page.hash())) throw new IOException("Recap archive page checksum mismatch");
        if (page.part() == 0 && page.lastPart()) return Optional.of(reader.read(new ByteArrayInputStream(bytes)));

        if (page.part() == 0) spool = Files.createTempFile("veiled-recap-row-", ".part");
        if (spool == null) throw new IOException("Recap row continuation without an initial page");
        Files.write(spool, bytes, StandardOpenOption.APPEND);
        if (!page.lastPart()) return Optional.empty();

        try (var input = Files.newInputStream(spool)) {
            return Optional.of(reader.read(input));
        } finally {
            removeSpool();
        }
    }

    private synchronized void removeSpool() {
        if (spool == null) return;
        try {
            Files.deleteIfExists(spool);
            spool = null;
        } catch (IOException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not release staged recap row", failure);
        }
    }
}
