package net.methanium.veiled.client.screen.cartography.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import net.methanium.veiled.client.screen.cartography.render.MapRasterPages.Window;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import org.junit.jupiter.api.Test;

class CartographyGestureRasterTest {
    @Test
    void previewsPaintAndErasureAcrossNativeAndOverviewTiles() {
        var source = PixelLayer.empty().paint(List.of(new PixelSpan(31, 31, 4, 0xFF326058)), 128, 128);
        var changes = List.of(new PixelSpan(31, 31, 3, 0), new PixelSpan(29, 33, 40, 0xFF707400));
        var expected = source.paint(changes, 128, 128);
        var gesture = new CartographyGestureRaster();

        for (var address : List.of(new RasterPageAddress(0, 0, 0), new RasterPageAddress(1, 1, 0),
                new RasterPageAddress(0, 0, 1), new RasterPageAddress(1, 0, 1), new RasterPageAddress(0, 0, 2))) {
            int count = 128 / address.side();
            gesture.use(changes, new Window(0, 0, count, count, 0, 0, address.detail()));
            assertEquals(address.read(expected), gesture.tile(address, address.read(source)));
        }
    }
}
