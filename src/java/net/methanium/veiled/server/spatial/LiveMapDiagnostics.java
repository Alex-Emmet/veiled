package net.methanium.veiled.server.spatial;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.cartography.editing.CartographyDiagnosticPages;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Diagnostics;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

public final class LiveMapDiagnostics {
    private final CartographyDiagnosticPages pages = new CartographyDiagnosticPages();
    private final List<CompletableFuture<Void>> readers = new ArrayList<>();
    private DetachedStorageDrain retirement;

    public byte[] read(CartographyDefinition book, Diagnostics query, IoCancellation cancellation, boolean verified) {
        for (String id : query.pageIds()) {
            cancellation.check();
            if (book.indexedPages().pageOrdinal(id) < 0)
                throw new IllegalArgumentException("Unknown diagnostics page: " + id);
        }
        var invalid = verified ? Set.<String>of() : pages.invalid(book, query.pageIds(), cancellation::check);
        return LiveMapPagesCodec.writeDiagnostics(invalid, CartographyLimits.PAGE_HEADER_WINDOW);
    }

    public void retain(CompletableFuture<Void> workerFinished) {
        if (retirement != null) throw new IllegalStateException("Live diagnostics are retired");
        readers.removeIf(CompletableFuture::isDone);
        readers.add(workerFinished);
    }

    public CompletableFuture<Void> retire() {
        if (retirement == null) {
            var settled = CompletableFuture.allOf(readers.toArray(CompletableFuture[]::new));
            retirement = DetachedStorageDrain.releaseAfterRetrying("live map diagnostics", settled, pages);
            readers.clear();
        }
        return retirement.settled();
    }
}
