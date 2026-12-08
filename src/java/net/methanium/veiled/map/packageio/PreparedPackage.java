package net.methanium.veiled.map.packageio;

import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

/** Staging belongs to this object until a durable repair journal takes ownership. */
public final class PreparedPackage implements AutoCloseable {
    private final Path work;
    private final MapRelease release;
    private Cleanup cleanup;

    PreparedPackage(Path work, MapRelease release, Closeable ownership) {
        this.work = work;
        this.release = release;
        this.cleanup = new Cleanup(work, ownership);
    }

    static Path lockPath(Path work){return work.getParent().resolveSibling(work.getParent().getFileName()+"-staging-locks").resolve(work.getFileName()+".lock");}
    public Path root(){return work.resolve("payload");}
    Path work(){return work;}
    MapRelease release(){return release;}
    void transfer() { cleanup.journalOwnsTree = true; }

    Closeable takeCleanup() {
        var owned = cleanup;
        cleanup = null;
        return owned;
    }

    void retainCleanup(CompletableFuture<Void> backingReleased) {
        DetachedStorageDrain.releaseAfterRetrying("package staging " + work, backingReleased, takeCleanup());
    }

    @Override public void close() throws IOException {
        var owned = takeCleanup();
        if (owned == null) return;
        try {
            owned.close();
        } catch (IOException | RuntimeException failure) {
            DetachedStorageDrain.releaseAfterRetrying("package staging " + work, CompletableFuture.completedFuture(null), owned);
            throw failure;
        }
    }

    private static final class Cleanup implements Closeable {
        private final Path work;
        private final Closeable ownership;
        private boolean journalOwnsTree;
        private boolean treeDeleted;
        private boolean unlocked;

        Cleanup(Path work, Closeable ownership) {
            this.work = work;
            this.ownership = ownership;
        }

        @Override public void close() throws IOException {
            if (!treeDeleted && !journalOwnsTree) {
                FileTreeOps.deleteTree(work);
                treeDeleted = true;
            }
            if (!unlocked) {
                ownership.close();
                unlocked = true;
            }
            Files.deleteIfExists(lockPath(work));
        }
    }
}
