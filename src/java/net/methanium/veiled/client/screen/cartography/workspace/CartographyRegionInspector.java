package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.cartography.ClientEditorOverlays;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.ObjectKind;
import net.methanium.veiled.client.screen.cartography.support.CartographyEditorOverlays;
import net.methanium.veiled.client.screen.cartography.support.CartographyRegionDraft;
import net.methanium.veiled.client.screen.cartography.support.MapRegionHandles;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.map.cartography.model.WorldXZ;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

final class CartographyRegionInspector {
    private final RegionInspectorContext ui;
    private final MapRegionHandles handles = new MapRegionHandles();
    String selectedRegionId() { return ClientMapEditorState.cartographyWorkspace().region(); }
    private void selectedRegionId(String id) { ClientMapEditorState.cartographyWorkspace().region(id); }
    private String creatingRegionId;
    private String windowPage;
    private int regionOffset;
    private MapPoint regionStart;
    private MapPoint resolutionPosition;
    private String resolvedPageId;
    private String previewResolvedPageId;

    CartographyRegionInspector(RegionInspectorContext ui) { this.ui = ui; }

    void build() {
        MapPage page = ui.page();
        if (page == null) return;
        if (!page.id().equals(windowPage)) {
            windowPage = page.id();
            regionOffset = 0;
        }
        int total = ClientMapEditorState.cartographyRegionCount(page.id());
        int rows = EditorCartographyPages.MAX_ROWS;
        int maximumOffset = total <= CartographyLimits.WORLD_REGIONS ? 0 : (total - 1) / rows * rows;
        regionOffset = Math.min(regionOffset, maximumOffset);
        ClientMapEditorState.requestCartographyRegions(page.id(), regionOffset);
        if (!ClientMapEditorState.cartographyRegionsReady(page.id())) {
            ui.caption(Component.translatable(ClientMapEditorState.cartographyRegionsFailed(page.id())
                ? "screen.veiled.cartography.load_failed" : "screen.veiled.map.loading").getString());
            return;
        }
        ui.caption(Component.translatable("screen.veiled.cartography.region_handles").getString());
        WorldXZ player = ui.playerWorld();
        if (player != null) {
            var candidate = previewRegion(page);
            var resolution = ClientMapEditorState.cartographyPosition(page.id(), player.x(), ui.playerY(), player.z(), candidate);
            resolutionPosition = page.projection().project(player.x(), player.z());
            resolvedPageId = resolution == null ? null : resolution.resolvedPage();
            previewResolvedPageId = resolution == null ? null : resolution.previewPage();
            if (resolution != null) {
                ui.caption(Component.translatable("screen.veiled.cartography.resolves_to", resolution.resolvedHeader().page().displayName()).getString());
                if (previewResolvedPageId != null && !previewResolvedPageId.equals(resolvedPageId)) {
                    ui.caption(Component.translatable("screen.veiled.cartography.preview_resolves_to",
                        resolution.previewHeader().page().displayName()).getString());
                }
            }
        } else {
            resolutionPosition = null;
            resolvedPageId = previewResolvedPageId = null;
        }

        if (ui.capturePending()) {
            ui.caption(Component.translatable("screen.veiled.cartography.first_captured").getString());
            ui.action("screen.veiled.cartography.capture_second", ui::captureSecondCorner);
            ui.action("screen.veiled.cartography.move_world", ui::leaveEditor);
            if (!ui.captureSubmissionPending()) ui.action("gui.cancel", ui::cancelCapture);
            return;
        }

        ui.action("screen.veiled.cartography.add_region", () -> {
            handles.clear();
            selectedRegionId(null);
            creatingRegionId = UUID.randomUUID().toString();
            ui.rebuild();
        });
        MapWorldRegion selected = region(page, selectedRegionId());
        if (selected == null && waitingForSelectedRegion(page)) {
            ui.caption(Component.translatable("screen.veiled.map.loading").getString());
            return;
        }
        if (selected == null && creatingRegionId == null) creatingRegionId = UUID.randomUUID().toString();
        var form = form(page, selected);
        buildFields(page, selected, form);
        if (selected == null) ui.action("screen.veiled.cartography.capture_first", () -> ui.checked(() -> captureFirst(page, form)));
        ui.action("screen.veiled.cartography.apply", () -> ui.checked(() -> applyRegion(page, selected, form)));
        if (handles.canSplit()) ui.action("screen.veiled.cartography.split_edge", () -> ui.checked(() -> {
            updateRegionFootprint(form, handles.split());
            handles.clear();
        }));
        if (handles.canRemove()) ui.action("screen.veiled.cartography.remove_vertex", () -> ui.checked(() -> {
            updateRegionFootprint(form, handles.remove());
            handles.clear();
        }));
        if (selected != null) {
            ui.action("screen.veiled.cartography.delete", () -> ui.submitAction(
                new MapEditorAction.RemoveMapWorldRegion(page.id(), selected.id())));
            ui.action("screen.veiled.cartography.use_gameplay_area", () -> ui.confirmAction(
                "screen.veiled.cartography.use_gameplay_area", new MapEditorAction.SetPlayArea(
                    selected.footprint().isEmpty()
                        ? new RectangleArea(selected.minX(), selected.minZ(), selected.maxX(), selected.maxZ())
                        : new PolygonArea(selected.footprint()))));
        }
        if (regionOffset > 0) ui.action("screen.veiled.map_editor.previous_page", () -> {
            regionOffset -= rows;
            ui.rebuild();
        });
        if (regionOffset < maximumOffset) ui.action("screen.veiled.map_editor.next_page", () -> {
            regionOffset += rows;
            ui.rebuild();
        });
        for (MapWorldRegion candidate : page.worldRegions()) ui.actionLiteral(candidate.name(), () -> {
            handles.clear();
            selectedRegionId(candidate.id());
            ui.rebuild();
        });
    }

    private void buildFields(MapPage page, MapWorldRegion region, CartographyInspectorFields.Binding form) {
        form.field("screen.veiled.cartography.region_name", region == null ? page.displayName() : region.name(),
            64, text -> !text.isBlank());
        form.field("screen.veiled.cartography.priority", region == null ? "0" : Integer.toString(region.priority()),
            11, InspectorWidgets::integer);
        WorldXZ player = ui.playerWorld();
        int x = region == null ? (player == null ? 0 : (int) Math.floor(player.x())) : region.minX();
        int y = region == null ? ui.playerBlockY() - 2 : region.minY();
        int z = region == null ? (player == null ? 0 : (int) Math.floor(player.z())) : region.minZ();
        int maxX = region == null ? x + 16 : region.maxX();
        int maxY = region == null ? y + 5 : region.maxY();
        int maxZ = region == null ? z + 16 : region.maxZ();
        form.field("screen.veiled.cartography.min_x", Integer.toString(x), 12, pairedBoundsValid(form, "min_x"));
        form.field("screen.veiled.cartography.max_x", Integer.toString(maxX), 12, pairedBoundsValid(form, "max_x"));
        form.field("screen.veiled.cartography.min_y", Integer.toString(y), 12, pairedBoundsValid(form, "min_y"));
        form.field("screen.veiled.cartography.max_y", Integer.toString(maxY), 12, pairedBoundsValid(form, "max_y"));
        form.field("screen.veiled.cartography.min_z", Integer.toString(z), 12, pairedBoundsValid(form, "min_z"));
        form.field("screen.veiled.cartography.max_z", Integer.toString(maxZ), 12, pairedBoundsValid(form, "max_z"));
        form.field("screen.veiled.cartography.footprint", region == null ? "" : formatVertices(region.footprint()),
            2048, text -> {
                try { return text.isBlank() || !parseVertices(text).isEmpty(); }
                catch (IllegalArgumentException failure) { return false; }
            });
    }

    private void applyRegion(MapPage page, MapWorldRegion selected, CartographyInspectorFields.Binding form) {
        String id = selected == null ? creatingRegionId : selected.id();
        var replacement = CartographyRegionDraft.parse(form.values()).toRegion(id);
        form.apply(new MapEditorAction.PutMapWorldRegion(page.id(), replacement), () -> {
            boolean stillEditing = ui.page() != null && ui.page().id().equals(page.id())
                && (selected == null ? id.equals(creatingRegionId) : id.equals(selectedRegionId()));
            if (stillEditing) {
                selectedRegionId(id);
                creatingRegionId = null;
            }
        });
    }

    private void captureFirst(MapPage page, CartographyInspectorFields.Binding form) {
        String id = creatingRegionId == null ? UUID.randomUUID().toString() : creatingRegionId;
        String name = form.value("screen.veiled.cartography.region_name");
        int priority = form.number("screen.veiled.cartography.priority");
        if (name == null || name.isBlank()) throw new IllegalArgumentException();
        form.apply(new MapEditorAction.CaptureMapCorner(page.id(), id, true, priority, name), () -> {
            creatingRegionId = id;
            ui.beginCapture(id, priority, name);
        });
    }

    boolean mouseClicked(MapPage page, MapCanvasTransform transform, MouseButtonEvent event) {
        if (page == null || transform == null || ui.arrivalSelecting()) return false;
        MapWorldRegion selected = region(page, selectedRegionId());
        if (selected != null) {
            try {
                if (handles.begin(regionFootprint(selected), page.projection(), transform, event.x(), event.y())) {
                    if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
                        handles.stopDragging();
                        ui.rebuild();
                    }
                    return true;
                }
            } catch (IllegalArgumentException failure) {
                ui.checked(() -> { throw failure; });
                return true;
            }
        }
        MapPoint canvas = transform.toCanvas(event.x(), event.y());
        MapWorldRegion hit = page.worldRegions().stream()
            .sorted(Comparator.comparingInt(MapWorldRegion::priority).reversed().thenComparing(MapWorldRegion::id))
            .filter(candidate -> net.methanium.veiled.map.cartography.model.MapPolygons.contains(candidate.outline().stream()
                .map(point -> page.projection().project(point.x(), point.y())).toList(), canvas))
            .findFirst().orElse(null);
        if (hit != null) {
            handles.clear();
            selectedRegionId(hit.id());
            ui.rebuild();
        } else if (selectedRegionId() == null && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            var world = page.projection().unproject(canvas);
            regionStart = new MapPoint(Math.floor(world.x()), Math.floor(world.z()));
        }
        return true;
    }

    boolean mouseDragged(MapPage page, MapCanvasTransform transform, MouseButtonEvent event) {
        if (regionStart != null) {
            drawRegion(page, transform, event.x(), event.y());
            return true;
        }
        if (!handles.dragging()) return false;
        List<MapPoint> points = handles.drag(page.projection(), transform, event.x(), event.y());
        if (points != null) {
            MapWorldRegion region = region(page, selectedRegionId());
            if (region != null) updateRegionFootprint(form(page, region), points);
        }
        return true;
    }

    boolean mouseReleased(MapPage page, MapCanvasTransform transform, MouseButtonEvent event) {
        if (regionStart != null) {
            drawRegion(page, transform, event.x(), event.y());
            regionStart = null;
            ui.rebuild();
            return true;
        }
        if (handles.dragging()) {
            handles.finish();
            ui.rebuild();
            return true;
        }
        return false;
    }

    private void drawRegion(MapPage page, MapCanvasTransform transform, double x, double y) {
        var world = page.projection().unproject(transform.toCanvas(x, y));
        double left = Math.min(regionStart.x(), Math.floor(world.x()));
        double right = Math.max(regionStart.x(), Math.floor(world.x()));
        double top = Math.min(regionStart.y(), Math.floor(world.z()));
        double bottom = Math.max(regionStart.y(), Math.floor(world.z()));
        if (left < right && top < bottom) updateRegionFootprint(form(page, null), List.of(
            new MapPoint(left, top), new MapPoint(right, top), new MapPoint(right, bottom), new MapPoint(left, bottom)));
    }

    private void updateRegionFootprint(CartographyInspectorFields.Binding form, List<MapPoint> points) {
        if (points == null || points.isEmpty()) throw new IllegalArgumentException("Invalid region footprint");
        form.set("screen.veiled.cartography.footprint", formatVertices(points));
        form.set("screen.veiled.cartography.min_x", Integer.toString((int) Math.floor(points.stream().mapToDouble(MapPoint::x).min().orElseThrow())));
        form.set("screen.veiled.cartography.max_x", Integer.toString((int) Math.ceil(points.stream().mapToDouble(MapPoint::x).max().orElseThrow())));
        form.set("screen.veiled.cartography.min_z", Integer.toString((int) Math.floor(points.stream().mapToDouble(MapPoint::y).min().orElseThrow())));
        form.set("screen.veiled.cartography.max_z", Integer.toString((int) Math.ceil(points.stream().mapToDouble(MapPoint::y).max().orElseThrow())));
        ui.rebuild();
    }

    private MapWorldRegion previewRegion(MapPage page) {
        MapWorldRegion selected = region(page, selectedRegionId());
        String id = selected == null ? creatingRegionId : selected.id();
        if (id == null) return null;
        try {
            var replacement = CartographyRegionDraft.parse(form(page, selected).values()).toRegion(id);
            return CartographyValidator.validRegion(replacement) ? replacement : null;
        } catch (IllegalArgumentException failure) {
            return null;
        }
    }

    CartographyEditorOverlays.RegionOverlayState overlayState(MapPage page) {
        MapWorldRegion selected = region(page, selectedRegionId());
        List<MapPoint> preview = null;
        try { preview = regionFootprint(selected); }
        catch (IllegalArgumentException ignored) { }
        return new CartographyEditorOverlays.RegionOverlayState(selectedRegionId(), preview,
            resolutionPosition, resolvedPageId, previewResolvedPageId);
    }

    void cancelGesture() {
        regionStart = null;
        handles.clear();
    }

    boolean dragging() { return regionStart != null || handles.dragging(); }
    void selectRegion(String id) { selectedRegionId(id); }
    String creatingRegionId() { return creatingRegionId; }
    void resumeCapture(String id) { selectedRegionId(id); }
    void resumeCreate(String id) { selectedRegionId(null); creatingRegionId = id; }

    private CartographyInspectorFields.Binding form(MapPage page, MapWorldRegion selected) {
        CartographyEditorForms.FormKey key = selected == null
            ? new CartographyEditorForms.FormKey(page.id(), "REGION_CREATE", creatingRegionId)
            : new CartographyEditorForms.FormKey(page.id(), "REGION", selected.id());
        return ui.fields().bind(key, selected, ui.cartographyRevision());
    }

    private List<MapPoint> regionFootprint(MapWorldRegion region) {
        if (region == null) return parseVertices(form(ui.page(), null).value("screen.veiled.cartography.footprint"));
        var form = form(ui.page(), region);
        String text = form.value("screen.veiled.cartography.footprint");
        return text == null || text.isBlank() ? region.outline() : parseVertices(text);
    }

    private Predicate<String> pairedBoundsValid(CartographyInspectorFields.Binding form, String key) {
        return text -> {
            if (!InspectorWidgets.integer(text)) return false;
            String opposite = key.startsWith("min_") ? "max_" + key.substring(4) : "min_" + key.substring(4);
            String value = form.value("screen.veiled.cartography." + opposite);
            return value == null || !InspectorWidgets.integer(value) || (key.startsWith("min_")
                ? Integer.parseInt(text) < Integer.parseInt(value)
                : Integer.parseInt(text) > Integer.parseInt(value));
        };
    }

    ClientEditorOverlays.Pinned selectedRegionPin(MapPage page) {
        var id = selectedRegionId();
        if (page == null || id == null || page.worldRegions().stream().anyMatch(region -> region.id().equals(id))) return null;
        return ClientMapEditorState.pinCartographyObject(page.id(), ObjectKind.REGION, id);
    }

    boolean waitingForSelectedRegion(MapPage page) {
        var reading = selectedRegionPin(page);
        return reading != null && reading.status() == ClientEditorOverlays.Status.LOADING;
    }

    boolean missingSelectedRegion(MapPage page) {
        return selectedRegionId() != null && region(page, selectedRegionId()) == null && !waitingForSelectedRegion(page);
    }

    private static MapWorldRegion region(MapPage page, String id) {
        if (page == null || id == null) return null;
        for (var region : page.worldRegions()) if (region.id().equals(id)) return region;
        var reading = ClientMapEditorState.pinCartographyObject(page.id(), ObjectKind.REGION, id);
        return reading != null && reading.value() instanceof MapWorldRegion found ? found : null;
    }

    private static List<MapPoint> parseVertices(String text) {
        if (text == null || text.isBlank()) return List.of();
        var vertices = new ArrayList<MapPoint>();
        for (String pair : text.split(";")) {
            String[] coordinates = pair.trim().split(",");
            if (coordinates.length != 2) throw new IllegalArgumentException("Enter X,Z pairs separated by semicolons");
            vertices.add(new MapPoint(Double.parseDouble(coordinates[0].trim()), Double.parseDouble(coordinates[1].trim())));
        }
        return new PolygonArea(vertices).vertices();
    }

    private static String formatVertices(List<MapPoint> points) {
        return points.stream().map(point -> point.x() + "," + point.y()).collect(java.util.stream.Collectors.joining("; "));
    }

}
