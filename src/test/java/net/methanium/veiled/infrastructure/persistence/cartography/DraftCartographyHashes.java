package net.methanium.veiled.infrastructure.persistence.cartography;

import java.io.IOException;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.raster.PixelTile;

public final class DraftCartographyHashes {
    public static String raster(PixelTile tile) throws IOException {
        return PackageHashes.sha256(DraftCartographyCodec.RASTER.encode(List.of(tile)));
    }

    public static String element(MapElement element) throws IOException {
        return PackageHashes.sha256(DraftCartographyCodec.ELEMENTS.encode(List.of(element)));
    }

    private DraftCartographyHashes() {}
}
