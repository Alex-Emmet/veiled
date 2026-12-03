package net.methanium.veiled.server.runtime;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

public final class PanoramaStorageRelease {
    private static final String SPOOL_OWNER = "veiled-panorama-upload-v1";
    private final Path spool;
    private FileLock lock;

    public record Upload(Path directory, Path marker) {
        public void open() throws IOException {
            if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) {
                Files.writeString(marker, SPOOL_OWNER, StandardOpenOption.CREATE_NEW);
            }
            if (!owned() || Files.isSymbolicLink(directory)) throw new IOException("Invalid panorama upload staging");
            Files.createDirectories(directory.resolve("faces"));
        }

        private boolean owned() throws IOException {
            return Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) && Files.size(marker) <= 128
                && Files.readString(marker).equals(SPOOL_OWNER);
        }

        private void delete() throws IOException {
            if (!owned()) return;
            if (Files.isSymbolicLink(directory)) throw new IOException("Symlink in owned upload storage");
            FileTreeOps.deleteTree(directory);
            Files.delete(marker);
        }
    }

    public record RetiredRead(InstalledPackageRegistry.Lease lease, CompletableFuture<Void> workerReturned,
            CompletableFuture<Void> discardedResult) {}

    public PanoramaStorageRelease(Path spool) {
        this.spool = spool;
    }

    public Upload upload(UUID id) {
        return new Upload(spool.resolve(id.toString()), spool.resolve(id + ".upload"));
    }

    public void acquire() throws IOException {
        Files.createDirectories(spool);
        var channel = FileChannel.open(spool.resolve(".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            lock = channel.tryLock();
            if (lock == null) throw new IOException("Panorama upload storage is in use");
        } catch (IOException | RuntimeException | Error failure) {
            try {
                channel.close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
        recoverUploads();
    }

    public void delete(Upload upload) throws IOException {
        if (lock != null && lock.isValid()) upload.delete();
    }

    private void recoverUploads() throws IOException {
        try (var files = Files.list(spool)) {
            for (var marker : files.filter(file -> file.getFileName().toString().matches(
                    "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.upload")).toList()) {
                var name = marker.getFileName().toString();
                new Upload(spool.resolve(name.substring(0, 36)), marker).delete();
            }
        }
    }

    public CompletableFuture<Void> release(CompletableFuture<Void> ioReturned, List<RetiredRead> reads) {
        var receipts = new ArrayList<CompletableFuture<Void>>();
        var spoolCleaned = DetachedStorageDrain.releaseAfterRetrying("panorama upload cleanup", ioReturned, () -> {
            if (lock != null && lock.isValid()) recoverUploads();
        }).settled();
        receipts.add(DetachedStorageDrain.releaseAfter("panorama upload lock", spoolCleaned, () -> {
            if (lock == null) return;
            lock.channel().close();
            lock = null;
        }).settled());
        for (var read : reads) {
            receipts.add(read.discardedResult());
            if (read.lease() != null) {
                receipts.add(DetachedStorageDrain.releaseAfter("panorama package source", read.workerReturned(),
                    read.lease()).settled());
            }
        }
        return CompletableFuture.allOf(receipts.toArray(CompletableFuture[]::new));
    }
}
