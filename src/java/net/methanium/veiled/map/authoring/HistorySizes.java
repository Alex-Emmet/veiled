package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.raster.PixelTile;

final class HistorySizes {
    private HistorySizes() {}

    static long fullState(MapDraftState state) {
        long bytes = 2048L
            + state.displayName().length() * 2L
            + state.playerSlots().size() * 512L
            + state.executionPositions().size() * 256L;

        for (var location : state.spatial().locations()) {
            bytes += 256L + (location.id().length() + location.labelKey().length()) * 2L;
        }
        for (var volume : state.spatial().triggerVolumes()) bytes += 128L + volume.id().length() * 2L;
        if (state.panorama() != null) bytes += 48L + state.panorama().contentDigest().length() * 2L;
        long pathBytes = Math.addExact(Math.multiplyExact(state.paths().points().size(), 96L),
            Math.multiplyExact(state.paths().links().size(), 96L));
        for (var binding : state.paths().destinationBindings()) {
            pathBytes = Math.addExact(pathBytes, Math.addExact(96L, Math.multiplyExact(binding.pointIds().size(), 32L)));
        }
        return Math.addExact(Math.addExact(bytes, pathBytes), cartography(state.cartography()));
    }

    static long cartography(CartographyDefinition definition) {
        if (definition == null) {
            return 0L;
        }

        long bytes = 512L;

        for (MapPage page : definition.pages()) {
            bytes += 1024L
                + page.displayName().length() * 2L
                + page.worldRegions().size() * 512L;

            for (PixelTile tile : page.drawing().pixels().tiles()) {
                bytes += 96L + tile.encodedBytes();
            }

            for (MapElement element : page.drawing().elements()) {
                if (element instanceof MapElement.Label label) {
                    bytes += 256L + label.text().length() * 2L;
                }
            }

            for (MapHotspot hotspot : page.hotspots()) {
                bytes += 512L
                    + hotspot.label().length() * 2L
                    + hotspot.polygon().size() * 64L;
            }
        }

        return bytes;
    }
}
