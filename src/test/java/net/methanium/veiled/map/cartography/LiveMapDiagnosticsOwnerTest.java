package net.methanium.veiled.map.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Diagnostics;
import net.methanium.veiled.server.spatial.LiveMapDiagnostics;
import org.junit.jupiter.api.Test;

class LiveMapDiagnosticsOwnerTest {
    @Test
    void queriesFullIndexByWindowAndRetiresOnlyAfterWorkerReturn() throws Exception {
        var source = book("page0");
        var diagnostics = new LiveMapDiagnostics();
        var first = new Diagnostics(List.of("page0", "page149"));
        var canceled = new IoCancellation();
        canceled.request();
        assertThrows(CancellationException.class, () -> diagnostics.read(source, first, canceled, false));
        var retry = new IoCancellation();
        assertEquals(Set.of("page149"), LiveMapPagesCodec.readDiagnostics(diagnostics.read(source, first, retry, false), first));
        var other = new Diagnostics(List.of("page125", "page130"));
        assertEquals(Set.copyOf(other.pageIds()), LiveMapPagesCodec.readDiagnostics(diagnostics.read(source, other, retry, false), other));
        assertEquals(Set.of(), LiveMapPagesCodec.readDiagnostics(diagnostics.read(source, other, retry, true), other));
        assertThrows(IllegalArgumentException.class,
            () -> diagnostics.read(source, new Diagnostics(List.of("missing")), retry, true));

        var exited = new CompletableFuture<Void>();
        diagnostics.retain(exited);
        var retired = diagnostics.retire();
        assertFalse(retired.isDone());
        assertThrows(IllegalStateException.class, () -> diagnostics.retain(CompletableFuture.completedFuture(null)));
        exited.complete(null);
        retired.get(5, TimeUnit.SECONDS);
    }

    @Test
    void replacementCancelsAnInProgressIndexWithoutRetiringItsWorkerEarly() throws Exception {
        var query = new Diagnostics(List.of("page149"));
        var owner = new LiveMapDiagnostics();
        var replacement = new LiveMapDiagnostics();
        var indexing = new CompletableFuture<Void>();
        var resume = new CompletableFuture<Void>();
        var checks = new AtomicInteger();
        var cancellation = new IoCancellation(() -> {
            if (checks.incrementAndGet() == 2) {
                indexing.complete(null);
                resume.orTimeout(5, TimeUnit.SECONDS).join();
                return true;
            }
            return false;
        });
        var released = new CompletableFuture<Void>();
        var source = CartographyReadLease.owned(book("page0"), () -> {
            released.complete(null);
            return released;
        });
        try (var worker = new WorldIoExecutor("M11-test", 2)) {
            var read = CartographyReadLease.retainDocument(source.document());
            var old = worker.submitCancellable(() -> owner.read(read.document(), query, cancellation, false), cancellation::request);
            owner.retain(old.workerFinished());
            var readRetired = old.workerFinished().thenCompose(ignored -> read.retire());
            try {
                indexing.get(5, TimeUnit.SECONDS);
                old.cancel();
                assertTrue(old.completion().isCancelled());
                var retired = owner.retire();
                assertFalse(retired.isDone());
                source.retire();
                assertFalse(released.isDone());
                var current = worker.submit(() -> replacement.read(book("page149"), query, new IoCancellation(), false));
                replacement.retain(current.workerFinished());
                resume.complete(null);
                CompletableFuture.allOf(retired, readRetired).get(5, TimeUnit.SECONDS);
                assertTrue(released.isDone());
                assertThrows(CartographyReadLease.BackingRetired.class,
                    () -> CartographyReadLease.retainDocument(source.document()));
                assertEquals(Set.of(), LiveMapPagesCodec.readDiagnostics(current.completion().get(5, TimeUnit.SECONDS), query));
            } finally {
                resume.complete(null);
            }
        } finally {
            CompletableFuture.allOf(owner.retire(), replacement.retire(), source.retire()).get(5, TimeUnit.SECONDS);
        }
    }

    private static CartographyDefinition book(String base) {
        var projection = new MapProjection(0, 0, 0, 0, 1, 1);
        var pages = IntStream.range(0, 150).mapToObj(index ->
            new MapPage("page" + index, "Page " + index, 32, 32, projection, MapDrawing.empty(), List.of(), List.of())).toList();
        return new CartographyDefinition(base, false, CartographyDefinition.PageFallback.BASE_PAGE, pages);
    }
}
