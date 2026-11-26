package net.methanium.veiled.client.screen.cartography.workspace;
import net.methanium.veiled.client.screen.cartography.support.CartographyEditorOverlays;
import net.methanium.veiled.client.screen.cartography.support.CartographyReferenceMarker;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer;
import net.methanium.veiled.client.screen.cartography.render.CartographyGestureRaster;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.cartography.render.MapRenderOptions;
import net.methanium.veiled.client.screen.cartography.render.MapPaperRenderer;

import net.methanium.veiled.client.editor.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.cartography.raster.PixelStroke;
import net.methanium.veiled.client.editor.CartographyEditClient;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.cartography.ClientEditorRaster;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.methanium.veiled.client.screen.cartography.workspace.MapCanvasToolController.Tool;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;

final class CartographyCanvasRenderer {
    private final CartographyGestureRaster gestureRaster = new CartographyGestureRaster();
    private final MapPaperRenderer paper = new MapPaperRenderer();
    private final CartographyEditorOverlays overlays = new CartographyEditorOverlays();

    MapPage visiblePage(MapPage page, long revision, CartographySettingsInspector settings, boolean paint, boolean labels, boolean links) {
        return overlays.visiblePage(ClientMapEditorState.cartographyOverlayPage(page), revision, new CartographyEditorOverlays.Options(
            paint, labels, links, settings.showReferences(), settings.hiddenLabelCategories()));
    }

    void render(GuiGraphicsExtractor graphics, Font font, MapPage currentPage, MapPage source,
            MapCanvasTransform transform, UiRect bounds, int paperKey, long revision, LocalPlayer player,
            MapEditorView view, MapCanvasToolController tools, CartographyPaintSettings paint,
            CartographySettingsInspector settingsInspector, CartographyPageInspector pageInspector,
            CartographyElementInspector elementInspector, CartographyRegionInspector regionInspector,
            CartographyProjectionInspector projectionInspector, boolean projectionMode, boolean linkMode,
            boolean labelMode, boolean regionMode, boolean selectionCurrent, boolean showGrid, int gridOpacity,
            int mouseX, int mouseY) {
        var paintMask = paper.extract(graphics, bounds, paperKey);
        var page = currentPage;
        if (projectionMode) page = projectionInspector.previewPage(page);
        List<PixelSpan> spans = tools.pixels(); var pending = CartographyEditClient.pixelPreview();
        var brush = net.methanium.veiled.client.editor.ClientWorldBrushState.get();
        if (spans.isEmpty() && brush != null && brush.pageId().equals(page.id())) spans = brush.preview();
        if (spans.isEmpty() && pending != null && pending.pageId().equals(page.id())) spans = pending.spans();
        if (spans.isEmpty() && bounds.contains(mouseX, mouseY)
                && settingsInspector.showPaint() && !settingsInspector.lockPaint()
                && (tools.tool == Tool.DRAW || tools.tool == Tool.ERASER || tools.tool == Tool.LINE
                    || tools.tool == Tool.OUTLINE || tools.tool == Tool.RECTANGLE)) {
            var cursor = transform.toCanvas(mouseX, mouseY);
            if (cursor.x() >= 0 && cursor.y() >= 0 && cursor.x() < page.width() && cursor.y() < page.height()) {
                var footprint = new PixelStroke(page.width(), page.height(), paint.diameter(),
                tools.tool == Tool.ERASER ? 0 : paint.color());
                var cell = new MapPoint(Math.clamp(Math.floor(cursor.x()), 0, currentPage.width() - 1),
                    Math.clamp(Math.floor(cursor.y()), 0, currentPage.height() - 1));
                footprint.segment(cell, cell);
                spans = footprint.spans(CartographyLimits.PIXEL_SPANS);
            }
        }
        List<MapPoint> polygon = tools.movedPolygon.isEmpty() ? tools.polygon : tools.movedPolygon;
        if (linkMode && !elementInspector.choosingArrival()
                && elementInspector.selectedHotspot() != null && tools.movedPolygon.isEmpty()) {
            var selectedLink = elementInspector.selectedHotspot();
            var closed = new ArrayList<>(selectedLink.polygon()); closed.add(selectedLink.polygon().getFirst()); polygon = closed;
        }
        MapElement preview = tools.preview != null ? tools.preview : CartographyEditClient.preview();
        if (preview == null && labelMode && selectionCurrent)
            preview = elementInspector.previewLabel();
        page = visiblePage(page, revision, settingsInspector, settingsInspector.showPaint(), settingsInspector.showLabels(), settingsInspector.showLinks());
        if (settingsInspector.showPaint() && !spans.isEmpty()) {
            var demand = new ClientEditorRaster.Demand(page.id(), page.width(), page.height(), transform, bounds);
            gestureRaster.use(spans, demand.window());
        } else gestureRaster.use(List.of(), null);
        var location = player == null ? null : ClientMapEditorState.cartographyPresence(page.id(), player.getX(), player.getY(), player.getZ());
        var marker = location == null ? null : MapPlayerMarker.of(page, player.getX(), player.getZ(), player.getYRot(), location.presence());
        MapCanvasRenderer.render(graphics, page, transform, new MapRenderOptions(settingsInspector.showLinks(), showGrid,
            elementInspector.choosingArrival() ? null : tools.selection.id(),
            settingsInspector.showLabels() ? preview : null, elementInspector.choosingArrival() ? List.of() : polygon, null,
            List.of(), gridOpacity, false, marker), bounds, paintMask, settingsInspector.showPaint()
                ? address -> gestureRaster.tile(address, ClientMapEditorState.cartographyTile(currentPage.id(), address)) : null);
        if (pageInspector.editingBounds() || pageInspector.draggingBounds()) {
            var proposal = pageInspector.previewBounds() == null
                ? new MapPageWindow(0, 0, source.width(), source.height())
                : pageInspector.previewBounds();
            var a = transform.toScreen(new MapPoint(proposal.left(), proposal.top()));
            var b = transform.toScreen(new MapPoint(proposal.right(), proposal.bottom()));
            graphics.outline((int) a.x(), (int) a.y(), Math.max(1, (int) (b.x() - a.x())), Math.max(1, (int) (b.y() - a.y())), 0xFFFFB64D);
            for (var point : List.of(new MapPoint(proposal.left(), proposal.top()), new MapPoint(proposal.right(), proposal.top()),
                    new MapPoint(proposal.right(), proposal.bottom()), new MapPoint(proposal.left(), proposal.bottom()))) {
                var handle = transform.toScreen(point);
                graphics.fill((int) handle.x() - 3, (int) handle.y() - 3, (int) handle.x() + 4, (int) handle.y() + 4, 0xFFFFB64D);
            }
        }
        if (settingsInspector.showReferences() && !elementInspector.choosingArrival()) overlays.renderReferenceMarkers(graphics, font, page, transform, bounds, CartographyReferenceMarker.from(view));
        if (elementInspector.choosingArrival() && elementInspector.arrivalPoint() != null) {
            graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
            var position = transform.toScreen(elementInspector.arrivalPoint());
            graphics.fill((int) position.x() - 3, (int) position.y() - 3, (int) position.x() + 4, (int) position.y() + 4, 0xFFE46820);
            graphics.disableScissor();
        }
        if (regionMode) {
            var issues = view.issues();
            overlays.renderRegions(graphics, font, page, transform, bounds, regionInspector.overlayState(source),
                region -> issues.stream().anyMatch(issue -> issue.cartography() != null
                    && issue.cartography().pageId().equals(source.id())
                    && issue.cartography().objectId().equals(region.id())));
        }
        if (projectionMode) {
            graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
            int sampleIndex = 0;
            for (var sample : projectionInspector.calibrationSamples()) {
                var position = transform.toScreen(sample.map());
                graphics.fill((int) position.x() - 2, (int) position.y() - 2, (int) position.x() + 3, (int) position.y() + 3, 0xFF367FA0);
                graphics.text(font, Integer.toString(++sampleIndex), (int) position.x() + 5, (int) position.y(), 0xFF367FA0, false);
            }
            if (projectionInspector.preview() != null) for (var sample : projectionInspector.verificationSamples()) {
                var world = sample.world();
                var actual = transform.toScreen(sample.map()); var projected = transform.toScreen(projectionInspector.preview().project(world.x(), world.z()));
                MapCanvasRenderer.line(graphics, actual, projected, 0xFFE46820);
                graphics.outline((int) actual.x() - 3, (int) actual.y() - 3, 7, 7, 0xFFE46820);
            }
            if (projectionInspector.preview() != null) for (var sample : projectionInspector.calibrationSamples()) {
                var world = sample.world();
                var existing = transform.toScreen(source.projection().project(world.x(), world.z()));
                var proposed = transform.toScreen(projectionInspector.preview().project(world.x(), world.z()));
                MapCanvasRenderer.line(graphics, existing, proposed, 0xFFB747D4);
                graphics.fill((int) existing.x() - 2, (int) existing.y() - 2, (int) existing.x() + 3, (int) existing.y() + 3, 0xFFB747D4);
            }
            graphics.disableScissor();
        }
    }
}
