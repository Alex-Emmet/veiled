package net.methanium.veiled.network.codec.cartography;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CartographyArchiveRasterDetailsTest {
    private static final int WIDTH = CartographyLimits.HISTORICAL_PAGE_DIMENSION;
    private static final int HEIGHT = 521;
    private static final int OCHRE = 0xFFBB7700;
    private static final int BLUE = 0xFF3355BB;
    @TempDir Path root;

    @Test
    void writesTheDirectBaseSamplePhaseAtEachDetailAndPreservesOldSnapshotsOnEdit() throws IOException {
        var pixels = fixture();
        Path path = root.resolve("details.bin");
        CartographyArchive.write(path, book(pixels));
        var restored = CartographyArchive.read(path, reference(path));
        var archived = restored.pages().getFirst().drawing().pixels();

        assertNotNull(archived.details());
        for (int detail = 0; detail <= archived.details().maxDetail(); detail++) {
            var coordinate = new RasterPageAddress(0, 0, detail);
            assertNotNull(coordinate.read(pixels));
            assertEquals(coordinate.read(pixels), coordinate.read(archived), "Detail " + detail);
        }
        var east = new RasterPageAddress(1, 0, 1);
        assertEquals(east.read(pixels), east.read(archived));
        assertNull(new RasterPageAddress(1, 1, 1).read(archived));
        CartographyArchive.validateDerived(restored, () -> {});

        var phaseTwo = new RasterPageAddress(0, 0, 2);
        assertEquals(OCHRE, phaseTwo.read(archived).decode()[0]);
        var modified = archived.paint(List.of(new PixelSpan(2, 2, 1, BLUE)), WIDTH, HEIGHT);
        assertNull(modified.details());
        assertEquals(BLUE, phaseTwo.read(modified).decode()[0]);
        assertEquals(OCHRE, phaseTwo.read(archived).decode()[0]);
    }

    @Test
    void addressedCoarseTileSkipsTheBaseRasterThroughTheRemoteReader() throws IOException {
        Path path = root.resolve("remote.bin");
        CartographyArchive.write(path, book(fixture()), CartographyArchiveRef.INDEXED_FORMAT);
        long baseEnd;
        try (var file = new RandomAccessFile(path.toFile(), "r")) {
            baseEnd = baseRasterEnd(file);
        }
        var source = new CountingSource(Files.readAllBytes(path));
        try (var opened = CartographyArchive.openVerified(reference(path), source)) {
            source.offsets.clear();
            var raster = opened.document().pages().getFirst().drawing().pixels();
            var coarse = new RasterPageAddress(0, 0, RasterPageAddress.HISTORICAL_MAX_DETAIL);
            assertEquals(coarse.read(fixture()), coarse.read(raster));
            assertEquals(2, source.offsets.size());
            assertTrue(source.offsets.stream().allMatch(offset -> offset >= baseEnd));
        }
        assertTrue(source.closed);
    }

    @Test
    void rejectsChangedDetailEvenWhenTheNewBytesAuthenticate() throws IOException {
        Path path = root.resolve("miscolored.bin");
        CartographyArchive.write(path, book(fixture()), CartographyArchiveRef.INDEXED_FORMAT);
        try (var file = new RandomAccessFile(path.toFile(), "rw")) {
            file.seek(baseRasterEnd(file));
            for (int section = 0; section < 3; section++) file.seek(file.readLong());
            file.skipBytes(Long.BYTES);
            file.seek(file.readLong());
            long start = file.readLong();
            int length = file.readInt();
            file.seek(start);
            var bytes = new byte[length];
            file.readFully(bytes);
            var tile = CartographyArchive.decode(bytes, PixelCodec::readTile);
            byte[] colors = tile.pixels();
            ByteBuffer.wrap(colors).putInt(Short.BYTES, BLUE);
            var miscolored = new PixelTile(tile.tileX(), tile.tileY(), colors);
            var rebuilt = CartographyArchive.encode(out -> PixelCodec.writeTile(out, miscolored));
            assertEquals(length, rebuilt.length);
            file.seek(start);
            file.write(rebuilt);
        }
        var authenticated = CartographyArchive.read(path, reference(path));
        assertThrows(IOException.class, () -> CartographyArchive.validateDerived(authenticated, () -> {}));
    }

    @Test
    void rejectsUnboundedDimensionsBeforeBuildingRasterDetailDirectories() {
        var page = new MapPage("base", "Base", Integer.MAX_VALUE, Integer.MAX_VALUE,
            new MapProjection(0, 0, 0, 0, 1, 1), MapDrawing.empty(), List.of(), List.of());
        var invalid = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
        assertThrows(IOException.class, () -> CartographyArchive.write(root.resolve("invalid.bin"), invalid));
    }

    @Test
    void sparseArchiveAndViewportAddressKeepWideTileCoordinatesDistinct() throws IOException {
        int width = 64_000;
        var spans = List.of(new PixelSpan(8_192, 0, 1, BLUE), new PixelSpan(0, 32, 1, OCHRE),
            new PixelSpan(40_001, 33, 1, BLUE));
        var pixels = PixelLayer.empty().paint(spans, width, width);
        var page = new MapPage("wide", "Wide", width, width, new MapProjection(0, 0, 0, 0, 1, 1),
            new MapDrawing(pixels, List.of()), List.of(), List.of());
        var archive = new CartographyDefinition("wide", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
        Path path = root.resolve("sparse.bin");
        CartographyArchive.write(path, archive, CartographyArchiveRef.SPARSE_FORMAT);
        try (var opened = CartographyArchive.openVerified(path, reference(path))) {
            var restored = opened.document().page("wide").drawing().pixels();
            assertEquals(BLUE, restored.sample(8_192, 0));
            assertEquals(OCHRE, restored.sample(0, 32));
            assertEquals(BLUE, restored.sample(40_001, 33));
            CartographyArchive.validateDerived(opened.document(), () -> {});
        }

        assertEquals(spans, PixelCodec.decompress(PixelCodec.compress(spans)));
        var raster = new net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Raster(
            List.of(new RasterPageAddress(1_250, 1, 0)));
        var buffer = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.writeRaster(buffer, raster);
            assertEquals(raster, net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.readRaster(buffer));
        } finally {
            buffer.release();
        }
    }

    private static long baseRasterEnd(RandomAccessFile file) throws IOException {
        file.seek(3 * Integer.BYTES);
        file.skipBytes(file.readInt());
        file.skipBytes(file.readInt());
        file.skipBytes(Long.BYTES + (WIDTH / PixelTile.SIZE + 1) * Integer.BYTES);
        return file.readLong();
    }

    @Test
    void historicalArchiveFallsBackToSourceAndReferenceCannotClaimAnotherFormat() throws IOException {
        Path path = root.resolve("legacy.bin");
        var original = book(fixture());
        CartographyArchive.write(path, original, CartographyArchiveRef.LEGACY_FORMAT);
        var reference = reference(path);
        var legacy = CartographyArchive.read(path, reference);
        var source = legacy.pages().getFirst().drawing().pixels();
        assertNull(source.details());
        var tile = new RasterPageAddress(0, 0, 2);
        assertEquals(tile.read(fixture()), tile.read(source));

        var wrong = new CartographyArchiveRef(CartographyArchive.FORMAT, reference.bytes(), reference.sha256());
        assertThrows(IOException.class, () -> CartographyArchive.read(path, wrong));
        assertThrows(IOException.class, () -> CartographyArchive.openVerified(wrong, new CountingSource(Files.readAllBytes(path))));
    }

    private static CartographyArchiveRef reference(Path path) throws IOException {
        return new CartographyArchiveRef(CartographyArchiveRef.encodedFormat(path), Files.size(path), PackageHashes.sha256(path));
    }

    private static CartographyDefinition book(PixelLayer pixels) {
        var page = new MapPage("base", "Base", WIDTH, HEIGHT, new MapProjection(0, 0, 0, 0, 1, 1),
            new MapDrawing(pixels, List.of()), List.of(), List.of());
        return new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
    }

    private static PixelLayer fixture() {
        var ink = new ArrayList<PixelSpan>();
        ink.add(new PixelSpan(0, 0, 1, BLUE));
        ink.add(new PixelSpan(3, 3, 1, BLUE));
        ink.add(new PixelSpan(65, 1, 1, BLUE));
        for (int shift = 0; shift < RasterPageAddress.HISTORICAL_MAX_DETAIL; shift++) {
            int sample = 1 << shift;
            ink.add(new PixelSpan(sample, sample, 1, OCHRE));
        }
        return PixelLayer.empty().paint(ink, WIDTH, HEIGHT);
    }

    private static final class CountingSource implements CartographyArchive.Source {
        private final byte[] bytes;
        private final List<Long> offsets = new ArrayList<>();
        private boolean closed;

        CountingSource(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override public void read(long offset, byte[] target, int start, int length) {
            offsets.add(offset);
            System.arraycopy(bytes, Math.toIntExact(offset), target, start, length);
        }

        @Override public void close() {
            closed = true;
        }
    }
}
