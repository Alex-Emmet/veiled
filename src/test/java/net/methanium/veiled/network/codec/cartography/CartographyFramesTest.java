package net.methanium.veiled.network.codec.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorDocument;
import net.methanium.veiled.map.cartography.CartographyFixtures;
import net.methanium.veiled.map.cartography.editing.CartographyEdits;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.validation.MapCompilationException;
import org.junit.jupiter.api.Test;

final class CartographyFramesTest {
    @Test
    void failedExplicitCloseRetainsTheSourceForRetry() {
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var store = new CartographyFrameStore(0, new CartographyArchive.Source() {
            @Override public void read(long offset, byte[] target, int start, int length) {
                throw new AssertionError("No source bytes expected");
            }

            @Override public void close() {
                if (attempts.incrementAndGet() == 1) throw new IllegalStateException("Source close failed");
            }
        });

        assertThrows(IllegalStateException.class, store::close);
        store.close();
        store.close();
        assertEquals(2, attempts.get());
    }

    @Test
    void streamsMultipleFramesAndCountsExactBytes() throws IOException {
        var book = book();
        var output = new ByteArrayOutputStream();
        long bytes = CartographyCodec.write(book, output, Long.MAX_VALUE);
        byte[] encoded = output.toByteArray();

        assertEquals(encoded.length, bytes);
        assertEquals(CartographyCodec.hash(encoded), CartographyCodec.inspect(book, bytes).sha256());
        assertEquals(book, CartographyCodec.read(new ByteArrayInputStream(encoded), bytes));
        assertThrows(IOException.class, () -> CartographyCodec.write(book, OutputStream.nullOutputStream(), bytes - 1));
        assertThrows(IOException.class, () -> CartographyCodec.read(new ByteArrayInputStream(encoded), bytes - 1));
        assertThrows(IOException.class, () -> CartographyCodec.read(new ByteArrayInputStream(Arrays.copyOf(encoded, encoded.length - 1)), bytes));
    }

    @Test
    void previewStreamBindsTheExactDeclaredLengthAndDigest() throws IOException {
        var book = book();
        var bytes = CartographyCodec.encode(book);
        var expected = new CartographyCodec.Content(bytes.length, CartographyCodec.hash(bytes));
        assertEquals(book, CartographyCodec.readVerified(new ByteArrayInputStream(bytes), expected));

        var wrongDigest = new CartographyCodec.Content(bytes.length, "0".repeat(64));
        assertThrows(IOException.class, () -> CartographyCodec.prepareVerified(new ByteArrayInputStream(bytes), wrongDigest));
        assertThrows(IOException.class, () -> CartographyCodec.prepareVerified(
            new ByteArrayInputStream(Arrays.copyOf(bytes, bytes.length - 1)), expected));
        try (var preview = CartographyCodec.prepareVerified(new ByteArrayInputStream(bytes), expected)) {
            assertEquals(expected, preview.content());
            assertTrue(Arrays.equals(bytes, preview.read(0, bytes.length)));
        }
    }

    @Test
    void rejectsDuplicateElementIdentityAcrossFrames() {
        var encoded = CartographyCodec.encode(book());
        var distinctId = "label-16".getBytes(StandardCharsets.UTF_8);
        for (int offset = 0; offset <= encoded.length - distinctId.length; offset++) {
            if (Arrays.equals(encoded, offset, offset + distinctId.length, distinctId, 0, distinctId.length)) {
                System.arraycopy("label-00".getBytes(StandardCharsets.UTF_8), 0, encoded, offset, distinctId.length);
                assertThrows(MapCompilationException.class, () -> CartographyCodec.decode(encoded));
                return;
            }
        }
        throw new AssertionError("Cross-frame label is absent");
    }

    @Test
    void rejectsAnOmittedRasterFrameBeforeReadingLabels() {
        var encoded = CartographyCodec.encode(book());
        var frames = ByteBuffer.wrap(encoded);
        int root = 2 * Integer.BYTES;
        int page = root + Integer.BYTES + frames.getInt(root);
        int firstRaster = page + Integer.BYTES + frames.getInt(page);
        int secondRaster = firstRaster + Integer.BYTES + frames.getInt(firstRaster);
        int next = secondRaster + Integer.BYTES + frames.getInt(secondRaster);
        byte[] missing = Arrays.copyOf(encoded, encoded.length - (next - secondRaster));
        System.arraycopy(encoded, next, missing, secondRaster, encoded.length - next);

        var failure = assertThrows(UncheckedIOException.class, () -> CartographyCodec.decode(missing));
        assertEquals("Unexpected cartography frame type", failure.getCause().getMessage());
    }

    @Test
    void documentValidityIsIndependentOfWholeTransferCapacity() throws IOException {
        var page = CartographyFixtures.page("base");
        var tiles = noisyTiles(700, 32);
        var drawing = new MapDrawing(new PixelLayer(tiles), List.of());
        var painted = new MapPage(page.id(), page.displayName(), 1024, 1024, page.projection(), drawing, List.of(), List.of());
        var book = new CartographyDefinition(page.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(painted));

        assertTrue(new CartographyValidator().validate(book).valid());
        assertTrue(CartographyCodec.write(book, OutputStream.nullOutputStream(), Long.MAX_VALUE) > CartographyLimits.DOCUMENT_BYTES);
        assertThrows(UncheckedIOException.class, () -> CartographyCodec.encode(book));
    }

    @Test
    void outOfOrderFragmentsBackIndexedReadsAndEditsAfterCacheEviction() throws IOException {
        var page = CartographyFixtures.page("base");
        var tiles = noisyTiles(80, 16);
        var painted = new MapPage(page.id(), page.displayName(), 512, 512, page.projection(),
            new MapDrawing(new PixelLayer(tiles), book().pages().getFirst().drawing().elements()), List.of(), List.of());
        var book = new CartographyDefinition(page.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(painted));
        var bytes = CartographyCodec.encode(book);
        int chunk = CartographyLimits.FRAGMENT_BYTES;

        try (var prepared = CartographyCodec.prepare(book, bytes.length);
                var transfer = new CartographyFragmentAssembler(CartographyCodec.hash(bytes), bytes.length, Math.ceilDiv(bytes.length, chunk))) {
            assertEquals(new CartographyCodec.Content(bytes.length, CartographyCodec.hash(bytes)), prepared.content());
            for (int i = Math.ceilDiv(bytes.length, chunk) - 1; i >= 0; i--) {
                int offset = i * chunk;
                assertEquals(i == 0, transfer.accept(i, prepared.read(offset, Math.min(chunk, bytes.length - offset))));
            }

            var decoded = transfer.decode().page(page.id()).drawing();
            var pixels = decoded.pixels();
            assertFalse(pixels.resident());
            assertEquals(80L * tiles.getFirst().encodedBytes(), pixels.encodedBytes());
            assertEquals(tiles.getFirst(), pixels.tile(0, 0));
            for (int row = 1; row < 5; row++) assertEquals(tiles.get(row * 16), pixels.tile(0, row));
            var edited = pixels.paint(List.of(new PixelSpan(0, 0, 1, 0xFFFFFFFF)), 512, 512);
            assertEquals(0xFFFFFFFF, edited.sample(0, 0));
            assertEquals(0xFF000000, pixels.sample(0, 0));
            assertEquals(pixels, pixels.patch(edited.difference(pixels)).patch(pixels.difference(edited)));
            assertEquals("label-16", decoded.elements().get(16).id());
        }
    }

    private static List<PixelTile> noisyTiles(int count, int columns) {
        var colors = new int[PixelTile.CELLS];
        for (int i = 0; i < colors.length; i++) colors[i] = 0xFF000000 | i;
        byte[] raster = PixelTile.encode(0, 0, colors).pixels();

        var tiles = new ArrayList<PixelTile>(count);
        for (int i = 0; i < count; i++) tiles.add(new PixelTile(i % columns, i / columns, raster));
        return tiles;
    }

    @Test
    void editorUndoReloadsBothRasterFramesAfterEviction() throws IOException {
        try (var store = new CartographyFrameStore()) {
            long length = CartographyCodec.write(book(), store.output(), CartographyLimits.DOCUMENT_BYTES);
            var draft = new MapDraft("test", "Test", "test", new CircularPlayArea(0, 0, 10));
            draft.setCartography(CartographyCodec.readStored(store, length));
            var editor = new MapEditorDocument(draft);
            var spans = List.of(new PixelSpan(0, 31, 1, 0xFF112233), new PixelSpan(0, 32, 1, 0xFF445566));

            assertTrue(editor.mutate(candidate -> {
                var previous = candidate.cartography();
                var page = previous.page("base");
                var edited = page.drawing().pixels().paint(spans, page.width(), page.height());
                var replacement = CartographyEdits.replacePage(previous,
                    CartographyEdits.drawing(page, new MapDrawing(edited, page.drawing().elements())));
                editor.validateCartographyMutation(replacement);
                candidate.setCartography(replacement);
            }));

            store.evictDecoded();
            assertTrue(editor.undoCartography());
            var restored = editor.draft().cartography().page("base").drawing().pixels();
            assertEquals(0xFFFFFFFF, restored.sample(0, 31));
            assertEquals(0xFFFFFFFF, restored.sample(0, 32));

            store.evictDecoded();
            assertTrue(editor.redoCartography());
            var painted = editor.draft().cartography().page("base").drawing().pixels();
            assertEquals(0xFF112233, painted.sample(0, 31));
            assertEquals(0xFF445566, painted.sample(0, 32));
            assertEquals(3L, editor.cartographyRevision());
        }
    }

    private static CartographyDefinition book() {
        var page = CartographyFixtures.page("base");
        var tiles = new ArrayList<PixelTile>();
        var labels = new ArrayList<MapElement>();
        var solid = new int[PixelTile.CELLS];
        Arrays.fill(solid, 0xFFFFFFFF);
        for (int index = 0; index < 17; index++) {
            tiles.add(PixelTile.encode(index % 16, index / 16, solid));
            var id = String.format(Locale.ROOT, "label-%02d", index);
            labels.add(new MapElement.Label(id, new MapPoint(index, 20), "Tile", 0xFFFFFFFF));
        }
        var drawing = new MapDrawing(new PixelLayer(tiles), labels);
        var painted = new MapPage(page.id(), page.displayName(), page.width(), page.height(), page.projection(), drawing, List.of(), List.of());
        return new CartographyDefinition(page.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(painted));
    }
}
