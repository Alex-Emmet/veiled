package net.methanium.veiled.server.runtime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PanoramaStorageReleaseTest {
    @Test void shutdownRetainsTheSpoolUntilTheWorkerReturns(@TempDir Path spool) throws Exception {
        var storage = new PanoramaStorageRelease(spool);
        storage.acquire();
        var upload = storage.upload(UUID.randomUUID());
        upload.open();
        var unrelated = Files.createDirectory(spool.resolve("unrelated"));
        var worker = new CompletableFuture<Void>();
        var settled = storage.release(worker, List.of());
        try {
            var successor = new PanoramaStorageRelease(spool);
            assertFalse(settled.isDone());
            assertThrows(OverlappingFileLockException.class, successor::acquire);
            successor.release(CompletableFuture.completedFuture(null), List.of()).get(10, TimeUnit.SECONDS);
            assertTrue(Files.exists(upload.marker()));

            worker.complete(null);
            settled.get(10, TimeUnit.SECONDS);
            assertFalse(Files.exists(upload.marker()));
            assertFalse(Files.exists(upload.directory()));
            assertTrue(Files.isDirectory(unrelated));
            successor.acquire();
            successor.release(CompletableFuture.completedFuture(null), List.of()).get(10, TimeUnit.SECONDS);
        } finally {
            worker.complete(null);
            settled.get(10, TimeUnit.SECONDS);
        }
    }
}
