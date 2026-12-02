package net.methanium.veiled.network.codec.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapHotspotAction;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Overlay;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CartographyArchiveOverlayIndexTest {
    @Test
    void skipsDistantBlocksAndKeepsAuthoredOrderAcrossReplies(@TempDir Path directory) throws Exception {
        var labels = IntStream.range(0, 296).<MapElement>mapToObj(i -> new MapElement.Label("label_" + i,
            i < 256 ? new MapPoint(450, 450) : new MapPoint(1, 140), "Label " + i, 0xFFFFFFFF)).toList();
        var hotspots = IntStream.range(0, 65).mapToObj(i -> hotspot(i, i == 64 ? 100 : 400)).toList();
        var page = new MapPage("base", "Base", 512, 512, new MapProjection(0, 0, 0, 0, 1, 1),
            new MapDrawing(labels), hotspots, List.of());
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
        var archive = directory.resolve("overlays.bin");
        assertEquals(128, query(page, 0).next());
        CartographyArchive.write(archive, book);
        var reopened = CartographyArchive.read(archive, Files.size(archive), PackageHashes.sha256(archive)).page("base");

        var first = query(reopened, 0);
        assertEquals(labels.subList(256, 280), first.labels());
        assertEquals(280, first.next());
        assertEquals(List.of(), first.hotspots());

        var second = query(reopened, first.next());
        assertEquals(labels.subList(280, 296), second.labels());
        assertEquals(List.of(hotspots.getLast()), second.hotspots());
        assertEquals(-1, second.next());
    }

    @Test
    void rejectsBoundsThatHideSourceRecords() throws IOException {
        var label = new MapElement.Label("hidden", new MapPoint(4, 4), "Hidden", 0xFFFFFFFF);
        var page = new MapPage("base", "Base", 512, 512, new MapProjection(0, 0, 0, 0, 1, 1),
            new MapDrawing(List.of(label)), List.of(), List.of());
        byte[] forged = ByteBuffer.allocate(4 * Double.BYTES).putDouble(100).putDouble(100)
            .putDouble(200).putDouble(200).array();

        try (var store = new CartographyFrameStore()) {
            long offset = store.append(forged);
            var opened = CartographyArchiveOverlayIndex.read(store, offset, store.length(), 1, 0);
            assertThrows(IOException.class, () -> CartographyArchiveOverlayIndex.verify(page, opened.labels(), opened.hotspots()));
        }
    }

    private static MapHotspot hotspot(int ordinal, int x) {
        var polygon = List.of(new MapPoint(x, 140), new MapPoint(x + 4, 140), new MapPoint(x, 144));
        return new MapHotspot("link_" + ordinal, "Door " + ordinal, polygon, 0,
            new MapHotspotAction.OpenPage("base", new MapPoint(1, 1)));
    }

    private static LiveMapPagesCodec.Overlays query(MapPage page, int offset) {
        var window = new Overlay(90, 120, 110, 200, 1, offset);
        return LiveMapPagesCodec.readOverlays(LiveMapPagesCodec.overlays(page, window), offset);
    }
}
