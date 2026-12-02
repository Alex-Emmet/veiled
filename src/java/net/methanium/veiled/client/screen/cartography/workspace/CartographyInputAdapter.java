package net.methanium.veiled.client.screen.cartography.workspace;
import net.methanium.veiled.client.screen.cartography.support.CartographyEditorJobs;
import net.methanium.veiled.client.screen.cartography.support.CartographyReferenceMarker;
import net.methanium.veiled.client.screen.cartography.support.CartographyWorkspaceLayout;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;

import net.methanium.veiled.client.editor.*;

import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.client.editor.CartographyEditClient;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

final class CartographyInputAdapter {
    interface Port {
        MapPage page();
        MapPage source();
        MapCanvasTransform transform();
        void transform(MapCanvasTransform transform);
        CartographyWorkspaceLayout layout();
        net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector inspector();
        boolean showPages();
        boolean brushFocused();
        boolean fieldFocused();
        boolean outsideBrush(double x, double y);
        void clearFocus();
        void applyBrushDiameter();
        void setInspector(net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector inspector);
        void refresh();
        void cancelGesture();
        void deleteSelection();
        void checked(Runnable action);
        boolean commit(MapEditorAction action);
        void error(String message);
        void previewAt(MapPoint point);
        void openReference(CartographyReferenceMarker marker);
        void confirmPageWindow(MapPageWindow window, boolean discardOutside);
        void finishPolygon();
        MapPage overlayPage(MapPage page, boolean labels, boolean links);
    }

    private final Port port;
    private final net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState workspace;
    private final MapCanvasToolController tools;
    private final CartographyPaintSettings paint;
    private final CartographyEditorJobs jobs;
    private final CartographyPageList pages;
    private final CartographyInspectorWidgets widgets;
    private final CartographyPageInspector pageInspector;
    private final CartographyRegionInspector regionInspector;
    private final CartographyProjectionInspector projectionInspector;
    private final CartographyElementInspector elementInspector;
    private final CartographySettingsInspector settingsInspector;
    private boolean selectingPreviewPosition;
    private boolean panning;

    CartographyInputAdapter(net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState workspace, Port port, MapCanvasToolController tools, CartographyPaintSettings paint,
            CartographyEditorJobs jobs, CartographyPageList pages, CartographyInspectorWidgets widgets,
            CartographyPageInspector pageInspector, CartographyRegionInspector regionInspector,
            CartographyProjectionInspector projectionInspector, CartographyElementInspector elementInspector,
            CartographySettingsInspector settingsInspector) {
        this.workspace = workspace; this.port = port;
        this.tools = tools;
        this.paint = paint;
        this.jobs = jobs;
        this.pages = pages;
        this.widgets = widgets;
        this.pageInspector = pageInspector;
        this.regionInspector = regionInspector;
        this.projectionInspector = projectionInspector;
        this.elementInspector = elementInspector;
        this.settingsInspector = settingsInspector;
    }

    boolean selectingPreviewPosition() { return selectingPreviewPosition; }
    void selectPreviewPosition() { selectingPreviewPosition = true; }
    void cancelCapture() { panning = false; }
    void openPreviewAtPlayer(net.minecraft.client.gui.screens.Screen back) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        if (player != null) openPreview(new net.methanium.veiled.client.screen.cartography.viewer.CartographyViewSource.WorldPosition(
            player.getX(), player.getY(), player.getZ(), player.getYRot()), back);
    }
    void openPreview(net.methanium.veiled.client.screen.cartography.viewer.CartographyViewSource.WorldPosition position,
            net.minecraft.client.gui.screens.Screen back) {
        String page = ClientMapEditorState.cartographyPage();
        selectingPreviewPosition = false;
        ClientMapEditorState.resolveCartographyPosition(page, position.x(), position.y(), position.z(), back,
            resolved -> ClientMapEditorState.openCartographyPreview(resolved.resolvedPage(), position, back));
    }

    boolean keyPressed(KeyEvent event) {
        if (port.brushFocused() && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
            port.applyBrushDiameter();
            return true;
        }
        if (event.isEscape() && selectingPreviewPosition) {
            selectingPreviewPosition = false;
            port.setInspector(net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.SETTINGS);
            return true;
        }
        if (port.fieldFocused()) return false;
        if (event.key() == InputConstants.KEY_X) { paint.swap(); port.refresh(); return true; }
        if (event.hasControlDown()) {
            if (event.key() == InputConstants.KEY_Z) {
                if (ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()) {
                    if (event.hasShiftDown() && ClientMapEditorState.view().cartography().canRedo()) port.commit(new MapEditorAction.RedoCartography());
                    else if (!event.hasShiftDown() && ClientMapEditorState.view().cartography().canUndo()) port.commit(new MapEditorAction.UndoCartography());
                }
                return true;
            }
            if (event.key() == InputConstants.KEY_Y) {
                if (ClientMapEditorState.cartographyReady() && ClientMapEditorState.view().cartography().canRedo()
                        && !CartographyEditClient.pending()) port.commit(new MapEditorAction.RedoCartography());
                return true;
            }
        }
        if (event.isEscape() && (projectionInspector.calibrating() || tools.eyedropper || !tools.pixels().isEmpty() || !tools.polygon.isEmpty())) {
            port.cancelGesture(); projectionInspector.cancelCapture(); tools.eyedropper = false; port.refresh(); return true;
        }
        if (event.key() == InputConstants.KEY_DELETE && tools.selection.id() != null) { port.deleteSelection(); return true; }
        if (event.key() == InputConstants.KEY_I) { tools.eyedropper = true; return true; }
        var next = tools.shortcut(event.key());
        if (next != null) { port.cancelGesture(); tools.selectTool(next); port.setInspector(net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.DRAWING); return true; }
        return false;
    }

    boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (port.brushFocused() && port.outsideBrush(event.x(), event.y())) port.applyBrushDiameter();
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && port.showPages() && pages.beginDrag(event.x(), event.y())) return true;
        var page = port.page(); var transform = port.transform();
        if (page == null || transform == null || !port.layout().canvas().contains(event.x(), event.y())) return false;
        port.clearFocus();
        if (event.button() == InputConstants.MOUSE_BUTTON_MIDDLE || tools.tool == MapCanvasToolController.Tool.PAN
                && port.inspector() != net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.REGIONS && !projectionInspector.calibrating()
                && !elementInspector.choosingArrival()) { panning = true; return true; }
        if (!ClientMapEditorState.cartographyReady() || CartographyEditClient.pending() || tools.filling()) return true;
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && pageInspector.beginBounds(page, transform, event.x(), event.y())) return true;
        if (port.inspector() == net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.REGIONS
                && (!ClientMapEditorState.cartographyRegionsReady(port.source().id()) || regionInspector.mouseClicked(port.source(), transform, event))) return true;
        if (!tools.acceptsButton(event.button())) return false;
        var raw = transform.toCanvas(event.x(), event.y());
        if (raw.x() < 0 || raw.y() < 0 || raw.x() >= page.width() || raw.y() >= page.height()) return true;
        MapPoint point = MapCanvasToolController.point(page, transform, event.x(), event.y());
        if (selectingPreviewPosition) { port.previewAt(point); return true; }
        if (elementInspector.choosingArrival()) { elementInspector.arrivalPoint(point); port.refresh(); return true; }
        if (settingsInspector.showReferences()) {
            var reference = CartographyReferenceMarker.from(ClientMapEditorState.view()).stream().filter(marker -> {
                var projected = page.projection().project(marker.position().x(), marker.position().y());
                var screen = transform.toScreen(projected);
                return Math.hypot(screen.x() - event.x(), screen.y() - event.y()) <= 9;
            }).findFirst().orElse(null);
            if (reference != null) { port.openReference(reference); return true; }
        }
        if (port.inspector() == net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.PROJECTION && projectionInspector.calibrating()) {
            port.checked(() -> projectionInspector.calibrateAt(point)); return true;
        }
        if (tools.tool == MapCanvasToolController.Tool.SELECT && !ClientMapEditorState.cartographyOverlaysReady(page.id())) return true;
        boolean labelsEnabled = !settingsInspector.lockLabels() && settingsInspector.showLabels();
        boolean linksEnabled = !settingsInspector.lockLinks() && settingsInspector.showLinks();
        tools.click(page, port.overlayPage(page, labelsEnabled, linksEnabled), point, event.x(), event.y(), transform.scale(),
            doubleClick, event.button(), labelsEnabled, linksEnabled, !settingsInspector.lockPaint() && settingsInspector.showPaint(),
            jobs, port::commit, port::error, port::refresh, port::checked,
            position -> { elementInspector.labelPosition(position); port.setInspector(net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.LABEL); },
            hotspot -> elementInspector.openLink(port.page(), hotspot, true), () -> port.setInspector(net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.LABEL),
            () -> port.setInspector(net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector.DRAWING));
        return true;
    }

    Boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        var transform = port.transform();
        if (panning && transform != null) { port.transform(transform.pan(dx, dy)); return true; }
        if (pageInspector.draggingBounds()) { pageInspector.dragBounds(transform, event.x(), event.y()); return true; }
        if (regionInspector.dragging()) return regionInspector.mouseDragged(port.source(), transform, event);
        if (ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending() && transform != null && port.page() != null
                && !elementInspector.choosingArrival()) {
            if (tools.dragInput(port.page(), transform, event.x(), event.y(), message -> { port.cancelGesture(); port.error(message); })) return true;
        }
        return null;
    }

    Boolean mouseReleased(MouseButtonEvent event) {
        if (port.showPages() && pages.endDrag(event.x(), event.y())) return true;
        if (panning) { panning = false; return true; }
        var transform = port.transform();
        if (regionInspector.dragging()) return regionInspector.mouseReleased(port.source(), transform, event);
        if (pageInspector.draggingBounds()) {
            var proposed = pageInspector.finishBounds();
            if (proposed != null) {
                pageInspector.updateWindowDraft(proposed);
                try { port.confirmPageWindow(proposed, pageInspector.discardOutside()); }
                catch (RuntimeException failure) { port.error(failure.getMessage()); port.refresh(); }
            }
            return true;
        }
        if (ClientMapEditorState.cartographyReady() && transform != null && port.page() != null && !elementInspector.choosingArrival()
                && tools.releaseInput(port.page(), transform, port.layout().canvas(), event.button(), event.x(), event.y(), port::commit,
                    port::finishPolygon, message -> { port.cancelGesture(); port.error(message); })) return true;
        return null;
    }

    boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        var layout = port.layout();
        if (layout.pages() != null && layout.pages().contains(x, y)) { pages.offset = Math.max(0, pages.offset - (int) vertical); port.refresh(); return true; }
        if (layout.inspector() != null && layout.inspector().contains(x, y)) { widgets.scroll(vertical); port.refresh(); return true; }
        var transform = port.transform();
        if (transform != null && layout.canvas().contains(x, y)) { port.transform(transform.zoom(x, y, Math.pow(1.15, vertical))); return true; }
        return false;
    }
}

final class CartographyGestureController {
    private final CartographyGeometryPreviewController preview;
    private final MapCanvasToolController tools;
    private final CartographyEditorJobs jobs;
    private final java.util.function.Supplier<CartographyInputAdapter> input;
    private final CartographyRegionInspector regions;

    CartographyGestureController(CartographyGeometryPreviewController preview, MapCanvasToolController tools,
            CartographyEditorJobs jobs, java.util.function.Supplier<CartographyInputAdapter> input, CartographyRegionInspector regions) {
        this.preview = preview;
        this.tools = tools;
        this.jobs = jobs;
        this.input = input;
        this.regions = regions;
    }

    void cancel() {
        preview.cancel();
        tools.cancel(jobs);
        input.get().cancelCapture();
        regions.cancelGesture();
        ClientMapEditorState.pendingStroke(java.util.List.of());
    }
}

final class CartographyViewport {
    CartographyWorkspaceLayout layout;
    MapCanvasTransform transform;
    boolean showPalette;
    int gridOpacity = 48;
    boolean showGrid = true;
    private final java.util.Map<String, MapCanvasTransform> transforms = new java.util.HashMap<>();
    private String transformedPage;

    boolean pageChanged(MapPage page) { return page != null && !page.id().equals(transformedPage); }

    void sync(MapPage page, java.util.function.Supplier<MapCanvasTransform> fit) {
        if (page == null) return;
        if (!page.id().equals(transformedPage)) {
            if (transform != null && transformedPage != null) transforms.put(transformedPage, transform);
            transform = transforms.get(page.id());
            transformedPage = page.id();
        }
        if (transform == null) transform = fit.get();
    }

    void resize(int width, int height, boolean showPages, boolean showInspector) {
        var previous = layout;
        layout = CartographyWorkspaceLayout.calculate(width, height, showPages, showInspector);
        if (previous == null || previous.canvas().equals(layout.canvas())) return;
        double dx = (layout.canvas().left() + layout.canvas().right() - previous.canvas().left() - previous.canvas().right()) / 2.0;
        double dy = (layout.canvas().top() + layout.canvas().bottom() - previous.canvas().top() - previous.canvas().bottom()) / 2.0;
        if (transform != null) transform = transform.pan(dx, dy);
        transforms.replaceAll((id, saved) -> saved.pan(dx, dy));
    }

    void center(MapPoint point) {
        if (layout == null) return;
        var bounds = layout.canvas();
        transform = transform.center(point, (bounds.left() + bounds.right()) / 2.0,
            (bounds.top() + bounds.bottom()) / 2.0);
    }
}

final class CartographyEditorInputPort implements CartographyInputAdapter.Port {
    record Commands(Runnable clearFocus, Runnable applyBrush, Runnable refresh, Runnable deleteSelection,
            java.util.function.Consumer<Runnable> checked, java.util.function.Predicate<MapEditorAction> commit,
            java.util.function.Consumer<String> error, java.util.function.Consumer<MapPoint> preview,
            java.util.function.Consumer<CartographyReferenceMarker> openReference,
            java.util.function.BiConsumer<MapPageWindow, Boolean> confirmWindow, Runnable finishPolygon,
            Overlay overlay) {}
    interface Overlay { MapPage apply(MapPage page, boolean labels, boolean links); }

    private final CartographyViewport viewport;
    private final CartographyElementInspector elements;
    private final java.util.function.Supplier<CartographyInspectorController> inspector;
    private final java.util.function.Supplier<CartographyGestureController> gesture;
    private final java.util.function.Supplier<net.minecraft.client.gui.components.EditBox> brush;
    private final java.util.function.Supplier<net.minecraft.client.gui.components.events.GuiEventListener> focus;
    private final Commands commands;

    CartographyEditorInputPort(CartographyViewport viewport, CartographyElementInspector elements,
            java.util.function.Supplier<CartographyInspectorController> inspector,
            java.util.function.Supplier<CartographyGestureController> gesture,
            java.util.function.Supplier<net.minecraft.client.gui.components.EditBox> brush,
            java.util.function.Supplier<net.minecraft.client.gui.components.events.GuiEventListener> focus, Commands commands) {
        this.viewport = viewport; this.elements = elements; this.inspector = inspector; this.gesture = gesture;
        this.brush = brush; this.focus = focus; this.commands = commands;
    }
    public MapPage source() {
        return ClientMapEditorState.cartographySelectedPage();
    }
    public MapPage page() { return elements.canvasPage(ClientMapEditorState.cartography(), source()); }
    public MapCanvasTransform transform() { return viewport.transform; }
    public void transform(MapCanvasTransform value) { viewport.transform = value; }
    public CartographyWorkspaceLayout layout() { return viewport.layout; }
    public net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector inspector() { return inspector.get().inspector(); }
    public boolean showPages() { return inspector.get().showingPages(); }
    public boolean brushFocused() { return brush.get() != null && focus.get() == brush.get(); }
    public boolean fieldFocused() { return focus.get() instanceof net.minecraft.client.gui.components.EditBox; }
    public boolean outsideBrush(double x, double y) {
        var field = brush.get();
        return x < field.getX() || x >= field.getX() + field.getWidth() || y < field.getY() || y >= field.getY() + field.getHeight();
    }
    public void clearFocus() { commands.clearFocus().run(); }
    public void applyBrushDiameter() { commands.applyBrush().run(); }
    public void setInspector(net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector value) { inspector.get().setInspector(value); }
    public void refresh() { commands.refresh().run(); }
    public void cancelGesture() { gesture.get().cancel(); }
    public void deleteSelection() { commands.deleteSelection().run(); }
    public void checked(Runnable action) { commands.checked().accept(action); }
    public boolean commit(MapEditorAction action) { return commands.commit().test(action); }
    public void error(String message) { commands.error().accept(message); }
    public void previewAt(MapPoint point) { commands.preview().accept(point); }
    public void openReference(CartographyReferenceMarker marker) { commands.openReference().accept(marker); }
    public void confirmPageWindow(MapPageWindow window, boolean discardOutside) { commands.confirmWindow().accept(window, discardOutside); }
    public void finishPolygon() { commands.finishPolygon().run(); }
    public MapPage overlayPage(MapPage page, boolean labels, boolean links) { return commands.overlay().apply(page, labels, links); }
}
