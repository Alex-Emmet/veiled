package net.methanium.veiled.network.codec.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.cartography.editing.CartographyEdits;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyPages;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapHotspotAction;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPageResolver;
import net.methanium.veiled.map.cartography.model.MapPlayerMarker;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CartographyArchiveNavigationTest {
    private static final List<MapPoint> POLYGON = List.of(new MapPoint(0, 0), new MapPoint(4, 0), new MapPoint(0, 4));
    private static final MapPoint FOCUS = new MapPoint(1, 1);

    @Test
    void looksUpOnlyMatchingRegionAndVisibleConnectionRecords(@TempDir Path directory) throws Exception {
        var regionReads = new AtomicInteger();
        var hotspotReads = new AtomicInteger();
        var regions = new CartographyRows<MapWorldRegion>(MapWorldRegion::id) {
            @Override public int size() {
                return 128;
            }

            @Override public MapWorldRegion get(int ordinal) {
                regionReads.incrementAndGet();
                int x = ordinal * 20;
                return new MapWorldRegion("region_" + ordinal, x, 0, 0, x + 10, 10, 10, 42);
            }
        };
        var hotspots = new CartographyRows<MapHotspot>(MapHotspot::id) {
            @Override public int size() {
                return 256;
            }

            @Override public MapHotspot get(int ordinal) {
                hotspotReads.incrementAndGet();
                return new MapHotspot("hotspot_" + ordinal, "Door " + ordinal, POLYGON, 0, new MapHotspotAction.OpenPage("base", FOCUS));
            }
        };
        var pages = List.of(page("base", List.of(), List.of()), page("remote", hotspots, regions));
        var path = directory.resolve("index.bin");
        try (var file = new RandomAccessFile(path.toFile(), "rw")) {
            CartographyArchiveNavigation.write(file, pages);
        }

        regionReads.set(0);
        hotspotReads.set(0);
        try (var store = new CartographyFrameStore(path)) {
            var index = new CartographyArchiveNavigation(store, 0, store.length(), pages, null);
            assertEquals(0, regionReads.get());
            assertEquals(0, hotspotReads.get());
            assertEquals("remote", index.matchingPage("base", 2541, 5, 1));
            assertEquals(1, regionReads.get());
            assertEquals(MapPlayerMarker.Presence.UNCONFIGURED, index.presence("base", 2541, 5, 1));
            assertEquals(MapPlayerMarker.Presence.OUTSIDE, index.presence("remote", 2541, 10, 1));
            assertEquals(MapPlayerMarker.Presence.INSIDE, index.presence("remote", 2541, 5, 1));
            assertEquals(2, regionReads.get());

            var window = index.connections("base", 150, 2);
            assertEquals(256, window.total());
            assertEquals(150, window.offset());
            assertEquals(List.of("Door 150", "Door 151"), window.rows().stream().map(CartographyPages.Connection::label).toList());
            assertEquals(2, hotspotReads.get());
        }
    }

    @Test
    void archiveRoundTripPreservesConnectionAndRegionPrioritySemantics(@TempDir Path directory) throws Exception {
        var low = new MapWorldRegion("low", -10, 0, -10, 10, 10, 10, Integer.MIN_VALUE);
        var footprint = List.of(new MapPoint(0, 0), new MapPoint(4, 0), new MapPoint(4, 2), new MapPoint(2, 2),
            new MapPoint(2, 4), new MapPoint(0, 4));
        var lift = new MapWorldRegion("lift", "Lift", 0, 0, 0, 10, 10, 10, 42, footprint);
        var link = new MapHotspot("gate", "Gate", POLYGON, 0, new MapHotspotAction.OpenPage("b", FOCUS));
        var pages = List.of(page("b", List.of(), List.of(low, lift)), page("a", List.of(link), List.of(low, lift)));
        var original = new CartographyDefinition("a", true, CartographyDefinition.PageFallback.BASE_PAGE, pages);
        var path = directory.resolve("cartography.bin");
        CartographyArchive.write(path, original);

        try (var input = Files.newInputStream(path)) {
            var restored = CartographyArchive.read(input, Files.size(path), PackageHashes.sha256(path));
            assertEquals("a", MapPageResolver.resolveOnOpen(restored, null, 1, 1, 1));
            assertEquals("b", MapPageResolver.resolveOnOpen(restored, "b", 3, 1, 3));
            assertEquals("a", MapPageResolver.resolveOnOpen(restored, "b", 0, 10, 0));
            var withoutRegions = CartographyEdits.regions(restored.page("a"), List.of());
            assertEquals("b", MapPageResolver.resolveWithRegionPage(restored, "a", 1, 1, 1, withoutRegions));
            assertEquals("b", MapPageResolver.resolveWithRegionPage(original, "a", 1, 1, 1, withoutRegions));
            assertEquals("a", MapPageResolver.resolveOnOpen(restored, "a", 1, 1, 1));
            assertEquals(original.indexedPages().connections("a", 0, 10), restored.indexedPages().connections("a", 0, 10));
            assertEquals(original.indexedPages().connections("b", 0, 10), restored.indexedPages().connections("b", 0, 10));
        }
    }

    @Test
    void sparseArchiveLooksUpAndEditsPagesPastTheLegacyWindow(@TempDir Path directory) throws Exception {
        var pages = new ArrayList<MapPage>();
        for (int ordinal = 0; ordinal < CartographyLimits.PAGES + 12; ordinal++) {
            pages.add(page("page_" + ordinal, List.of(), List.of()));
        }
        var last = pages.getLast();
        var labels = IntStream.range(0, CartographyLimits.ELEMENTS + 1).<MapElement>mapToObj(index ->
            new MapElement.Label("label_" + index, FOCUS, "Label " + index, 0xFFFFFFFF)).toList();
        var links = IntStream.rangeClosed(0, CartographyLimits.HOTSPOTS).mapToObj(index ->
            new MapHotspot("link_" + index, "Link " + index, POLYGON, index,
                new MapHotspotAction.OpenPage(pages.getFirst().id(), FOCUS))).toList();
        var regions = IntStream.rangeClosed(0, CartographyLimits.WORLD_REGIONS).mapToObj(index ->
            new MapWorldRegion("region_" + index, index * 3, 0, 0, index * 3 + 2, 1, 1, index)).toList();
        pages.set(pages.size() - 1, new MapPage(last.id(), last.displayName(), last.width(), last.height(), last.projection(),
            new MapDrawing(labels), links, regions));

        var book = new CartographyDefinition(pages.getFirst().id(), false, CartographyDefinition.PageFallback.BASE_PAGE, pages);
        var path = directory.resolve("sparse.bin");
        assertThrows(IOException.class, () -> CartographyArchive.write(path, book, CartographyArchiveRef.INDEXED_FORMAT));
        CartographyArchive.write(path, book, CartographyArchiveRef.SPARSE_FORMAT);
        byte[] stored = Files.readAllBytes(path);
        var bytesRead = new AtomicInteger();
        CartographyArchive.Source source = new CartographyArchive.Source() {
            @Override public void read(long offset, byte[] target, int start, int count) {
                bytesRead.addAndGet(count);
                System.arraycopy(stored, Math.toIntExact(offset), target, start, count);
            }

            @Override public void close() {}
        };
        var reference = new CartographyArchiveRef(CartographyArchiveRef.SPARSE_FORMAT, stored.length, PackageHashes.sha256(stored));
        try (var opened = CartographyArchive.openVerified(reference, source)) {
            var restored = opened.document();
            assertEquals(pages.size(), restored.pages().size());
            assertEquals(last.id(), restored.indexedPages().window(pages.size() - 1, 1).getFirst().id());
            var selected = restored.page(last.id());
            assertEquals(labels.getLast(), selected.drawing().elements().getLast());
            assertEquals(labels.size() - 1, CartographyRows.freeze(selected.drawing().elements()).indexOfId(labels.getLast().id()));
            assertEquals(links.getLast(), selected.hotspots().getLast());
            assertEquals(regions.getLast(), selected.worldRegions().getLast());
            assertEquals(links.getLast().label(), restored.indexedPages().connections(book.basePageId(), links.size() - 1, 1)
                .rows().getFirst().label());

            var changed = CartographyEdits.replacePage(restored, CartographyEdits.rename(selected, "Changed"));
            assertEquals(List.of(pages.size() - 1), changed.indexedPages().changedOrdinals(restored.indexedPages()).orElseThrow());
            assertEquals("Changed", changed.page(last.id()).displayName());
            assertTrue(bytesRead.get() < stored.length / 8, "Opening and editing read too much of the archive");
        }
    }

    private static MapPage page(String id, List<MapHotspot> hotspots, List<MapWorldRegion> regions) {
        return new MapPage(id, id, 64, 64, new MapProjection(0, 0, 0, 0, 1, 1), MapDrawing.empty(), hotspots, regions);
    }
}
