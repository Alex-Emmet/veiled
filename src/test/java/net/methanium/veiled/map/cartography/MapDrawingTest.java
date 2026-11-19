package net.methanium.veiled.map.cartography;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import net.methanium.veiled.map.persistence.MapJson;
import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;
import org.junit.jupiter.api.Test;

class MapDrawingTest {
    private static final int INK = 0xFF493426;
    private int sample(PixelLayer layer, int x, int y) {
        return layer.tiles().stream().filter(tile -> tile.tileX() == x / 32 && tile.tileY() == y / 32)
            .mapToInt(tile -> tile.decode()[y % 32 * 32 + x % 32]).findFirst().orElse(0);
    }
    @Test void sparseTilesCrossBoundariesAndEraseWithoutMutatingSnapshots() {
        var spans = PixelPainting.line(31, 31, 33, 33, INK);
        var layer = PixelLayer.empty().paint(spans, 64, 64);
        assertEquals(2, layer.tiles().size());
        assertEquals(INK, sample(layer, 31, 31)); assertEquals(INK, sample(layer, 32, 32));
        assertEquals(0, sample(layer, 31, 32));
        var erased = layer.paint(PixelPainting.line(31, 31, 33, 33, 0), 64, 64);
        assertTrue(erased.tiles().isEmpty()); assertEquals(INK, sample(layer, 32, 32));
        assertThrows(IllegalArgumentException.class, () -> layer.paint(List.of(new PixelSpan(64, 0, 1, INK)), 64, 64));
        assertThrows(IllegalArgumentException.class, () -> new PixelSpan(-1, 0, 1, INK));
        assertThrows(IllegalArgumentException.class, () -> new PixelSpan(0, 0, 1, 0xAA493426));
    }
    @Test void filledAndOutlineRectanglesIncludeBothEndpointsAndSingleCells() {
        var single = PixelPainting.rectangle(5, 5, 5, 5, INK, false);
        assertEquals(List.of(new PixelSpan(5, 5, 1, INK)), single);
        var outline = PixelLayer.empty().paint(PixelPainting.rectangle(4, 4, 1, 1, INK, false), 8, 8);
        assertEquals(INK, sample(outline, 1, 2)); assertEquals(0, sample(outline, 2, 2));
        var filled = PixelLayer.empty().paint(PixelPainting.rectangle(1, 1, 4, 4, INK, true), 8, 8);
        assertEquals(INK, sample(filled, 2, 2)); assertEquals(INK, sample(filled, 4, 4));
    }
    @Test void bucketUsesFourConnectedCellsAndCanErase() {
        var border = PixelLayer.empty().paint(PixelPainting.rectangle(1, 1, 6, 6, INK, false), 8, 8);
        int blue = 0xFF0000FF;
        var filled = border.paint(PixelPainting.fill(border, 8, 8, 2, 2, blue), 8, 8);
        assertEquals(blue, sample(filled, 5, 5)); assertEquals(0, sample(filled, 0, 0));
        assertTrue(PixelPainting.fill(filled, 8, 8, 3, 3, blue).isEmpty());
        var erased = filled.paint(PixelPainting.fill(filled, 8, 8, 2, 2, 0), 8, 8);
        assertEquals(border, erased);
        var diagonal = PixelLayer.empty().paint(PixelPainting.line(0, 0, 2, 2, INK), 3, 3);
        var one = diagonal.paint(PixelPainting.fill(diagonal, 3, 3, 0, 0, blue), 3, 3);
        assertEquals(blue, sample(one, 0, 0)); assertEquals(INK, sample(one, 1, 1));
    }
    @Test void maximumLengthGesturesFitOneCompressedAction() {
        for (var spans : List.of(PixelPainting.line(0, 0, 8191, 8191, INK), PixelPainting.rectangle(0, 0, 8191, 8191, INK, true))) {
            byte[] compressed = PixelCodec.compress(spans);
            assertTrue(compressed.length < CartographyLimits.ACTION_BYTES - 128);
            assertEquals(spans, PixelCodec.decompress(compressed));
        }
        assertThrows(RuntimeException.class, () -> PixelCodec.decompress(new byte[] {1, 2, 3}));
    }
    @Test void tileBytesAreImmutableAndPersistenceRejectsMalformedRuns() {
        var layer = PixelLayer.empty().paint(List.of(new PixelSpan(0, 0, 32, INK)), 32, 32);
        var tile = layer.tiles().getFirst(); byte[] copy = tile.pixels(); copy[0]++;
        assertEquals(INK, tile.decode()[0]);
        assertThrows(IllegalArgumentException.class, () -> new PixelTile(0, 0, new byte[6]));
        assertThrows(IllegalArgumentException.class, () -> new PixelLayer(List.of(tile, tile)));
        var drawing = new MapDrawing(layer, List.of(new MapElement.Label("name", new MapPoint(1, 1), "Stairs", INK)));
        assertEquals(drawing, MapJson.create().fromJson(MapJson.create().toJson(drawing), MapDrawing.class));
    }
    @Test void authoritativeDeltasPreserveUnchangedTilesAndRemoveErasedTiles() {
        var original = CartographyFixtures.book(); var page = original.page("base");
        var drawing = new MapDrawing(page.drawing().pixels().paint(List.of(new PixelSpan(0, 0, 10, INK)), 512, 512), page.drawing().elements());
        var painted = CartographyEdits.replacePage(original, CartographyEdits.drawing(page, drawing));
        var delta = CartographyDeltaCodec.decode(CartographyDeltaCodec.encode(CartographyDelta.between(original, painted)));
        assertEquals(1, delta.changes().getFirst().page().drawing().pixels().tiles().size());
        assertEquals(painted, delta.apply(original));
        var erased = CartographyEdits.replacePage(painted, CartographyEdits.drawing(painted.page("base"), MapDrawing.empty()));
        assertEquals(erased, CartographyDeltaCodec.decode(CartographyDeltaCodec.encode(CartographyDelta.between(painted, erased))).apply(painted));
    }
}
