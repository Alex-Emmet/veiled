package net.methanium.veiled.client.navigation;

import java.io.Closeable;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.search.NavigationWorkLeases;

final class ClientNavigationReader {
    private final PagedNavigationFile file;
    private final NavigationWorkLeases reads;
    private final ClientNavigationRetirement.CleanupReceipt cleanup;
    private boolean retiring;

    ClientNavigationReader(PagedNavigationFile file, Closeable owned) {
        this.file = file;
        reads = new NavigationWorkLeases(owned::close);
        cleanup = new ClientNavigationRetirement.CleanupReceipt("Navigation reader", reads::retire);
    }

    synchronized Read retain() {
        return retiring ? null : new Read(this, file, reads.retain());
    }

    CompletableFuture<Void> retire() {
        synchronized (this) {
            retiring = true;
        }
        return cleanup.start();
    }

    record Read(ClientNavigationReader owner, PagedNavigationFile file, Runnable release) implements AutoCloseable {
        @Override public void close() { release.run(); }
    }
}
