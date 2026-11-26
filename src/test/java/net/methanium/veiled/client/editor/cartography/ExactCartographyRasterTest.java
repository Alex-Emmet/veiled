package net.methanium.veiled.client.editor.cartography;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import org.junit.jupiter.api.Test;

class ExactCartographyRasterTest {
    private static final int INK = 0xFF294C60;

    @Test
    void retirementLetsTheCurrentReaderFinishAndRejectsNewReaders() throws Exception {
        var source = PixelLayer.empty().paint(List.of(new PixelSpan(31, 31, 2, INK)), 64, 64);
        try (var raster = new ExactCartographyRaster(2); var worker = Executors.newSingleThreadExecutor()) {
            assertEquals(1, raster.append(0, List.of(source.tile(0, 0)), 32));
            assertEquals(2, raster.append(1, List.of(source.tile(1, 0)), 32));

            var started = new CountDownLatch(1);
            var proceed = new CompletableFuture<Void>();
            var reading = worker.submit(() -> raster.read(pixels -> {
                started.countDown();
                proceed.orTimeout(10, TimeUnit.SECONDS).join();
                return pixels.sample(32, 31);
            }));
            try {
                assertTrue(started.await(10, TimeUnit.SECONDS));
                raster.close();
                assertThrows(CancellationException.class, () -> raster.read(PixelLayer::tiles));
            } finally {
                proceed.complete(null);
            }
            assertEquals(INK, reading.get(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void rejectsReadBudgetAndOutOfOrderChunks() throws IOException {
        var source = PixelLayer.empty().paint(List.of(new PixelSpan(31, 31, 2, INK)), 64, 64);
        try (var oversized = new ExactCartographyRaster(2);
                var unordered = new ExactCartographyRaster(2)) {
            assertThrows(IOException.class, () -> oversized.append(0, source.tiles(), CartographyLimits.DOCUMENT_BYTES + 1));
            assertThrows(IOException.class, () -> unordered.append(0, source.tiles().reversed(), 64));
        }
    }
}
