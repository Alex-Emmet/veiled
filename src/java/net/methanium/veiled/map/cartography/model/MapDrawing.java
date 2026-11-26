package net.methanium.veiled.map.cartography.model;

import net.methanium.veiled.map.cartography.raster.*;

import java.util.List;
import java.util.Objects;

/** Raster paint and independently selectable text overlays. */
public record MapDrawing(PixelLayer pixels, List<MapElement> elements) {
    public MapDrawing { Objects.requireNonNull(pixels); elements = CartographyRows.freeze(elements, MapElement::id); }
    public MapDrawing(List<MapElement> elements) { this(PixelLayer.empty(), elements); }
    public static MapDrawing empty() { return new MapDrawing(PixelLayer.empty(), List.of()); }
}
