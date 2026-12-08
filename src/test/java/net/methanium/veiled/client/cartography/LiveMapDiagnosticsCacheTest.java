package net.methanium.veiled.client.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.client.screen.cartography.support.CartographyValidationCache.Status;
import org.junit.jupiter.api.Test;

class LiveMapDiagnosticsCacheTest {
    @Test
    void disjointWindowsRetainKnownResultsAndRetryOnlyUnknownPages() {
        var cache = new ClientLiveMapDiagnostics();
        cache.visible(List.of("a", "b"));
        assertNull(cache.next("a", 0));
        assertEquals(Status.PENDING, cache.status("b").status());
        var first = cache.next("a", 0);
        assertEquals(List.of("a", "b"), first.pageIds());
        cache.accept(first, Set.of("b"));
        assertEquals(Set.of("b"), cache.status("b").invalidPages());

        cache.visible(List.of("c", "d"));
        var next = cache.next("b", 1);
        assertEquals(List.of("c", "d"), next.pageIds());
        cache.fail(next, 1);
        assertEquals(Status.FAILED, cache.status("d").status());
        assertEquals(Status.READY, cache.status("a").status());
        assertNull(cache.next("b", 20));
        assertEquals(next, cache.next("b", 21));
        cache.accept(next, Set.of());
        assertEquals(Status.READY, cache.status("d").status());
        assertEquals(Set.of("b"), cache.status("b").invalidPages());
        assertNull(cache.next("b", 22));
        assertEquals(Status.PENDING, new ClientLiveMapDiagnostics().status("b").status());
    }
}
