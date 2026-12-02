package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.Set;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class CartographyEditorOverlays {
    public CartographyEditorOverlays() {}
    public record Options(
        boolean showPaint,
        boolean showLabels,
        boolean showLinks,
        boolean showReferenceMarkers,
        Set<String> hiddenLabelCategories
    ) {
        public Options {
            hiddenLabelCategories = Set.copyOf(hiddenLabelCategories);
        }
    }

    public record RegionOverlayState(
        String selectedRegionId,
        java.util.List<net.methanium.veiled.map.cartography.model.MapPoint> previewFootprint,
        net.methanium.veiled.map.cartography.model.MapPoint resolutionPosition,
        String resolvedPageId,
        String previewResolvedPageId
    ) {
        public RegionOverlayState {
            previewFootprint = previewFootprint == null ? null : java.util.List.copyOf(previewFootprint);
        }
    }

    private record CacheKey(MapPage source, long revision, Options options) {}
    private CacheKey cacheKey;
    private MapPage cachedPage;

    public MapPage visiblePage(MapPage source, long revision, Options options) {
        CacheKey nextKey = new CacheKey(source, revision, options);
        if (nextKey.equals(cacheKey)) return cachedPage;

        cacheKey = nextKey;
        cachedPage = new MapPage(
            source.id(),
            source.displayName(),
            source.width(),
            source.height(),
            source.projection(),
            new MapDrawing(
                options.showPaint() ? source.drawing().pixels() : PixelLayer.empty(),
                options.showLabels()
                    ? source.drawing().elements().stream()
                        .filter(element -> !(element instanceof MapElement.Label label)
                            || !options.hiddenLabelCategories().contains(label.style().category()))
                        .toList()
                    : java.util.List.of()
            ),
            options.showLinks() ? source.hotspots() : java.util.List.of(),
            source.worldRegions()
        );
        return cachedPage;
    }

    public void renderReferenceMarkers(
            GuiGraphicsExtractor graphics,
            Font font,
            MapPage page,
            MapCanvasTransform transform,
            UiRect bounds,
            List<CartographyReferenceMarker> markers
    ) {
        graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        for (CartographyReferenceMarker marker : markers) {
            MapPoint projected = page.projection().project(marker.position().x(), marker.position().y());
            MapPoint screen = transform.toScreen(projected);
            int color = switch (marker.kind()) {
                case DAY_SPAWN -> 0xFFE9B949;
                case HOUSE -> 0xFF53B7A5;
                case MEETING_SEAT, MEETING_AREA -> 0xFF7F91D0;
                case EXECUTION -> 0xFFE16D69;
            };
            if (marker.radius() > 0) {
                var ring = new java.util.ArrayList<MapPoint>();
                for (int i = 0; i < 24; i++) {
                    double angle = Math.PI * 2 * i / 24;
                    ring.add(page.projection().project(marker.position().x() + marker.radius() * Math.cos(angle),
                        marker.position().y() + marker.radius() * Math.sin(angle)));
                }
                MapCanvasRenderer.outline(graphics, transform, ring, color & 0x88FFFFFF, true);
            }
            graphics.fill((int) screen.x() - 4, (int) screen.y() - 1, (int) screen.x() + 5, (int) screen.y() + 2, color);
            graphics.fill((int) screen.x() - 1, (int) screen.y() - 4, (int) screen.x() + 2, (int) screen.y() + 5, color);
            graphics.text(font, marker.label(), (int) screen.x() + 6, (int) screen.y() - 4, color, true);
        }
        graphics.disableScissor();
    }

    public void renderRegions(
            GuiGraphicsExtractor graphics,
            Font font,
            MapPage page,
            MapCanvasTransform transform,
            UiRect bounds,
            RegionOverlayState state,
            Predicate<MapWorldRegion> invalid
    ) {
        graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        if (state.selectedRegionId() == null && state.previewFootprint() != null) {
            MapCanvasRenderer.outline(graphics, transform,
                state.previewFootprint().stream().map(point -> page.projection().project(point.x(), point.y())).toList(),
                0xFFE46820, true);
        }
        for (MapWorldRegion region : page.worldRegions()) {
            List<MapPoint> points = region.id().equals(state.selectedRegionId()) && state.previewFootprint() != null
                ? state.previewFootprint() : region.outline();
            List<MapPoint> projected = points.stream()
                .map(point -> page.projection().project(point.x(), point.y()))
                .toList();
            int color = region.id().equals(state.selectedRegionId())
                ? 0xFFE46820
                : 0xFF000000 | (Objects.hash(region.priority(), region.id()) & 0x7F7F7F) | 0x606060;
            if (invalid.test(region)) color = 0xFFD43A30;
            MapCanvasRenderer.outline(graphics, transform, projected, color, true);
            MapPoint label = transform.toScreen(projected.getFirst());
            graphics.text(font, region.name() + " [" + region.priority() + "]",
                (int) label.x() + 5, (int) label.y() + 5, color, false);
        }
        if (state.resolutionPosition() != null) {
            MapPoint point = transform.toScreen(state.resolutionPosition());
            int color = page.id().equals(state.resolvedPageId()) ? 0xFF55C878 : 0xFFE46820;
            graphics.fill((int) point.x() - 5, (int) point.y() - 1, (int) point.x() + 6, (int) point.y() + 2, color);
            graphics.fill((int) point.x() - 1, (int) point.y() - 5, (int) point.x() + 2, (int) point.y() + 6, color);
            if (state.previewResolvedPageId() != null && !state.previewResolvedPageId().equals(state.resolvedPageId()))
                graphics.outline((int) point.x() - 7, (int) point.y() - 7, 15, 15, 0xFFB747D4);
        }
        graphics.disableScissor();
    }
}
