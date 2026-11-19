package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.editor.*;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector;
import java.util.function.*;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;

final class CartographyInspectorAdapter {
    interface Port {
        void caption(String text); void action(String key, Runnable callback); void actionLiteral(String text, Runnable callback);
        void checked(Runnable callback); void rebuild(); boolean submitAction(MapEditorAction action); void confirmAction(String key, MapEditorAction action);
        MapPage page(); EditBox localField(String key, String initial, int maxLength, Predicate<String> validator);
        String value(String key); int number(String key); boolean creatingPage(); void confirmDiscard(Runnable confirmed);
        void removePage(MapPage page); boolean hasIncomingLinks(String pageId); void inspectIncomingLinks(MapPage page);
        void startRedirect(MapPage page); void startCopy(); void setNewPageId(String pageId); String brushDiameter();
        void startWorldBrush(MapEditorAction action); void openColorPicker(CartographyPaintSettings.Slot slot); void cancelGesture();
        void openLinkGraph(); void focusIssue(net.methanium.veiled.network.view.cartography.MapEditorIssueView issue); void previewAtPlayer();
        void selectPreviewPosition(); void openElementColorPicker(int color, IntConsumer onApply); void deleteSelection();
        boolean selectionRevisionCurrent(); void openLinkInspector(); void chooseLinkDestination(); void useLabelInspector();
        void useDrawingInspector(); boolean isEditingLabel(String id); boolean isEditingLink(String id); void centerCanvas(MapPoint point);
        boolean arrivalSelecting(); boolean captureSubmissionPending(); void captureRegion(); void beginCapture(String id, int priority, String name);
        boolean gridVisible(); void toggleGrid(); void colorSlot(CartographyPaintSettings.Slot slot, int color);
        void assignPalette(String name, int color, CartographyPaintSettings.Slot slot); void setEyedropper(); void addGridOpacity();
        void finishPolygon(); boolean paletteVisible(); void setPaletteVisible(boolean visible);
    }
    private final Port port;
    private final net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState workspace;
    private final CartographyInspectorFormHost formHost;
    private final CartographyGeometryPreviewController geometryPreview;
    private final MapCanvasToolController tools;
    private final CartographyPaintSettings paint;
    private final Minecraft minecraft = Minecraft.getInstance();
    CartographyInspectorAdapter(net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState workspace, Port port, CartographyInspectorFormHost formHost, CartographyGeometryPreviewController geometryPreview,
            MapCanvasToolController tools, CartographyPaintSettings paint) {
        this.workspace = workspace; this.port = port; this.formHost = formHost; this.geometryPreview = geometryPreview; this.tools = tools; this.paint = paint;
    }
    PageInspectorUi pageUi() { return new PageInspectorUi(); }
    ElementInspectorUi elementUi() { return new ElementInspectorUi(); }
    ProjectionUi projectionUi() { return new ProjectionUi(); }
    RegionUi regionUi() { return new RegionUi(); }
    DrawingUi drawingUi() { return new DrawingUi(); }
    private abstract class InspectorUi implements InspectorWidgets, InspectorCommands {
        @Override public final void caption(String text) { port.caption(text); }
        @Override public final void action(String key, Runnable callback) { port.action(key, callback); }
        @Override public final void actionLiteral(String text, Runnable callback) { port.actionLiteral(text, callback); }
        @Override public final void checked(Runnable callback) { port.checked(callback); }
        @Override public final void rebuild() { port.rebuild(); }
        @Override public final CartographyInspectorFields fields() { return formHost.fields(); }
        @Override public final boolean submitAction(MapEditorAction action) { return port.submitAction(action); }
        @Override public final void confirmAction(String key, MapEditorAction action) { port.confirmAction(key, action); }
        public final MapPage page() { return port.page(); }
        public final CartographyDefinition definition() { return ClientMapEditorState.cartography(); }
        public final long cartographyRevision() {
            var revisions = workspace.revisions();
            return revisions == null ? -1 : revisions.cartography();
        }
        public final net.methanium.veiled.map.cartography.model.WorldXZ playerWorld() {
            return minecraft.player == null ? null
                : new net.methanium.veiled.map.cartography.model.WorldXZ(minecraft.player.getX(), minecraft.player.getZ());
        }
    }
    class PageInspectorUi extends InspectorUi implements PageInspectorContext, SettingsInspectorContext, WorldBrushInspectorContext {
        @Override public EditBox localField(String key, String initial, int maxLength, Predicate<String> validator) {
            return port.localField(key, initial, maxLength, validator);
        }
        @Override public String value(String key) {
            return key.equals("new_page") ? (port.creatingPage() ? "true" : null) : port.value(key);
        }
        @Override public int number(String key) { return port.number(key); }
        @Override public boolean submit(MapEditorAction action) { return port.submitAction(action); }
        public boolean formDirty(CartographyEditorForms.FormKey key) { return formHost.forms().dirty(key); }
        public boolean formPending(CartographyEditorForms.FormKey key) {
            var draft = formHost.forms().draft(key);
            return draft != null && draft.pending();
        }
        public void discardForm(CartographyEditorForms.FormKey key) { formHost.forms().discard(key); }
        public void confirmDiscard(Runnable confirmed) { port.confirmDiscard(confirmed); }
        @Override public void confirmResize(MapEditorAction.SetPageDimensions.Mode mode, CartographyInspectorFields.Binding form) {
            geometryPreview.confirmResize(mode, form);
        }
        @Override public void confirmPageWindow(MapPageWindow window, boolean discardOutside, CartographyInspectorFields.Binding form) {
            geometryPreview.confirmPageWindow(window, discardOutside, form);
        }
        @Override public void removePage(MapPage page) { port.removePage(page); }
        @Override public boolean hasIncomingLinks(String pageId) { return port.hasIncomingLinks(pageId); }
        @Override public void inspectIncomingLinks(MapPage page) { port.inspectIncomingLinks(page); }
        @Override public void startRedirect(MapPage page) { port.startRedirect(page); }
        @Override public void startCopy() { port.startCopy(); }
        @Override public int pageIndex(MapPage page) { return definition().pages().indexOf(page); }
        @Override public String playerX() { return Double.toString(minecraft.player == null ? 0 : minecraft.player.getX()); }
        @Override public String playerZ() { return Double.toString(minecraft.player == null ? 0 : minecraft.player.getZ()); }
        @Override public void setNewPageId(String pageId) { port.setNewPageId(pageId); }
        @Override public CartographyPaintSettings paintSettings() { return paint; }
        @Override public String brushDiameter() {
            return port.brushDiameter();
        }
        @Override public int playerBlockY() { return minecraft.player == null ? 0 : minecraft.player.blockPosition().getY(); }
        @Override public boolean worldBrushActive() { return net.methanium.veiled.client.editor.ClientWorldBrushState.get() != null; }
        @Override public void startWorldBrush(MapEditorAction action) { port.startWorldBrush(action); }
        @Override public void openBrushColor(CartographyPaintSettings.Slot slot) { port.openColorPicker(slot); }
        @Override public void clearSelection() { tools.selection.id(null); }
        @Override public void cancelGesture() { port.cancelGesture(); }
        @Override public void openLinkGraph() { port.openLinkGraph(); }
        @Override public List<net.methanium.veiled.network.view.cartography.MapEditorIssueView> issues() {
            var view = ClientMapEditorState.view();
            return view == null ? List.of() : view.issues();
        }
        @Override public void focusIssue(net.methanium.veiled.network.view.cartography.MapEditorIssueView issue) {
            port.focusIssue(issue);
        }
        @Override public void previewAtPlayer() { port.previewAtPlayer(); }
        @Override public void selectPreviewPosition() { port.selectPreviewPosition(); }
    }
    final class ElementInspectorUi extends PageInspectorUi implements CartographyElementInspector.Ui {
        @Override public MapElement selectedElement() { return tools.selection.element(port.page()); }
        @Override public CartographyEditorForms.FormDraft formDraft(CartographyEditorForms.FormKey key) { return formHost.forms().draft(key); }
        @Override public void openColorPicker(int initialColor, java.util.function.IntConsumer onApply) {
            port.openElementColorPicker(initialColor, onApply);
        }
        @Override public void deleteSelection() { port.deleteSelection(); }
        @Override public boolean selectionRevisionCurrent() { return port.selectionRevisionCurrent(); }
        @Override public void openLinkInspector() { port.openLinkInspector(); }
        @Override public void chooseLinkDestination() { port.chooseLinkDestination(); }
        @Override public void useLabelInspector() { port.useLabelInspector(); }
        @Override public void useDrawingInspector() { port.useDrawingInspector(); }
        @Override public boolean isEditingLabel(String elementId) { return port.isEditingLabel(elementId); }
        @Override public boolean isEditingLink(String hotspotId) { return port.isEditingLink(hotspotId); }
    }
    final class ProjectionUi extends InspectorUi implements ProjectionInspectorContext {
        @Override public void centerCanvas(MapPoint point) { port.centerCanvas(point); }
        @Override public void leaveEditorForCalibration() { minecraft.gui.setScreen(null); }
    }
    final class RegionUi extends InspectorUi implements RegionInspectorContext {
        @Override public int playerBlockY() { return minecraft.player == null ? 0 : minecraft.player.blockPosition().getY(); }
        @Override public double playerY() { return minecraft.player == null ? 0 : minecraft.player.getY(); }
        @Override public boolean arrivalSelecting() { return port.arrivalSelecting(); }
        @Override public boolean capturePending() { return ClientMapEditorState.capturedRegionId() != null; }
        @Override public boolean captureSubmissionPending() { return port.captureSubmissionPending(); }
        @Override public String capturedRegionName() { return ClientMapEditorState.capturedRegionName(); }
        @Override public int capturedRegionPriority() { return ClientMapEditorState.capturedRegionPriority(); }
        @Override public void captureSecondCorner() { port.captureRegion(); }
        @Override public void beginCapture(String id, int priority, String name) { port.beginCapture(id, priority, name); }
        @Override public void leaveEditor() { minecraft.gui.setScreen(null); }
        @Override public void cancelCapture() { ClientMapEditorState.capturedRegion(null, null, 0); port.rebuild(); }
    }
    final class DrawingUi extends InspectorUi implements DrawingInspectorContext {
        @Override public CartographyPaintSettings paint() { return paint; }
        @Override public String toolName() { return tools.tool.name().toLowerCase(Locale.ROOT); }
        @Override public boolean gridVisible() { return port.gridVisible(); }
        @Override public void toggleGrid() { port.toggleGrid(); }
        @Override public void openColorPicker(CartographyPaintSettings.Slot slot) { port.openColorPicker(slot); }
        @Override public void colorSlot(CartographyPaintSettings.Slot slot, int color) { port.colorSlot(slot, color); }
        @Override public void assignPalette(String name, int color, CartographyPaintSettings.Slot slot) {
            port.assignPalette(name, color, slot);
        }
        @Override public void setEyedropper() { port.setEyedropper(); }
        @Override public void setPaintSource(CartographyPaintSource source) { paint.setSource(source); }
        @Override public void addGridOpacity() { port.addGridOpacity(); }
        @Override public void finishPolygon() { port.finishPolygon(); }
        @Override public void cancelPolygon() { port.cancelGesture(); port.rebuild(); }
        @Override public boolean polygonPending() { return tools.tool == MapCanvasToolController.Tool.POLYGON && !tools.polygon.isEmpty(); }
        @Override public Map<String, Integer> palette() { return ClientMapEditorState.cartography().palette(); }
        @Override public boolean paletteVisible() { return port.paletteVisible(); }
        @Override public void setPaletteVisible(boolean visible) { port.setPaletteVisible(visible); }
    }
}

final class CartographyInspectorPort implements CartographyInspectorAdapter.Port {
    interface BeginCaptureHandler { void call(String id, int priority, String name); }
    interface AssignPaletteHandler { void call(String name, int color, CartographyPaintSettings.Slot slot); }
    record Commands(
        Consumer<Runnable> checked,
        Runnable rebuild,
        Predicate<MapEditorAction> submitAction,
        BiConsumer<String, MapEditorAction> confirmAction,
        Function<String, String> value,
        ToIntFunction<String> number,
        Consumer<Runnable> confirmDiscard,
        Supplier<String> brushDiameter,
        Consumer<MapEditorAction> startWorldBrush,
        Consumer<CartographyPaintSettings.Slot> openColorPicker,
        Runnable openLinkGraph,
        Consumer<net.methanium.veiled.network.view.cartography.MapEditorIssueView> focusIssue,
        Runnable previewAtPlayer,
        BiConsumer<Integer, java.util.function.IntConsumer> openElementColorPicker,
        Runnable deleteSelection,
        BooleanSupplier captureSubmissionPending,
        Runnable captureRegion,
        BeginCaptureHandler beginCapture,
        BiConsumer<CartographyPaintSettings.Slot, Integer> colorSlot,
        AssignPaletteHandler assignPalette,
        Runnable addGridOpacity,
        Runnable finishPolygon
    ) {}
    private final CartographyInspectorWidgets widgets;
    private final CartographyViewport viewport;
    private final MapCanvasToolController tools;
    private final Supplier<CartographyElementInspector> elements;
    private final net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState workspace;
    private final java.util.function.Supplier<CartographyInspectorController> inspector;
    private final java.util.function.Supplier<CartographyPageRemoval> pageRemoval;
    private final java.util.function.Supplier<CartographyGestureController> gesture;
    private final java.util.function.Supplier<CartographyInputAdapter> input;
    private final Runnable refresh;
    private final Commands commands;
    CartographyInspectorPort(CartographyInspectorWidgets widgets, CartographyViewport viewport, MapCanvasToolController tools,
            Supplier<CartographyElementInspector> elements, net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState workspace,
            java.util.function.Supplier<CartographyInspectorController> inspector, java.util.function.Supplier<CartographyPageRemoval> pageRemoval,
            java.util.function.Supplier<CartographyGestureController> gesture, java.util.function.Supplier<CartographyInputAdapter> input,
            Runnable refresh, Commands commands) {
        this.widgets = widgets; this.viewport = viewport; this.tools = tools; this.elements = elements; this.workspace = workspace;
        this.inspector = inspector; this.pageRemoval = pageRemoval; this.gesture = gesture; this.input = input;
        this.refresh = refresh; this.commands = commands;
    }
    private MapPage source() {
        var book = net.methanium.veiled.client.editor.ClientMapEditorState.cartography();
        return book == null ? null : book.page(net.methanium.veiled.client.editor.ClientMapEditorState.cartographyPage());
    }
    public void caption(String text) { widgets.caption(text); }
    public void action(String key, Runnable callback) { widgets.action(key, callback); }
    public void actionLiteral(String text, Runnable callback) { widgets.actionLiteral(text, callback); }
    public void checked(Runnable callback) { commands.checked().accept(callback); }
    public void rebuild() { commands.rebuild().run(); }
    public boolean submitAction(MapEditorAction action) { return commands.submitAction().test(action); }
    public void confirmAction(String key, MapEditorAction action) { commands.confirmAction().accept(key, action); }
    public MapPage page() { return source(); }
    public EditBox localField(String key, String initial, int maxLength, Predicate<String> validator) { return widgets.localField(key, initial, maxLength, validator); }
    public String value(String key) { return commands.value().apply(key); }
    public int number(String key) { return commands.number().applyAsInt(key); }
    public boolean creatingPage() { return inspector.get().creatingPage(); }
    public void confirmDiscard(Runnable confirmed) { commands.confirmDiscard().accept(confirmed); }
    public void removePage(MapPage page) { pageRemoval.get().removePage(page); }
    public boolean hasIncomingLinks(String pageId) { return !pageRemoval.get().incomingLinks(pageId).isEmpty(); }
    public void inspectIncomingLinks(MapPage page) { pageRemoval.get().inspectIncomingLinks(page); }
    public void startRedirect(MapPage page) { inspector.get().beginRedirect(page.id()); refresh.run(); }
    public void startCopy() { inspector.get().startCopy(); refresh.run(); }
    public void setNewPageId(String pageId) { inspector.get().pageCreationSubmitted(pageId); }
    public String brushDiameter() { return commands.brushDiameter().get(); }
    public void startWorldBrush(MapEditorAction action) { commands.startWorldBrush().accept(action); }
    public void openColorPicker(CartographyPaintSettings.Slot slot) { commands.openColorPicker().accept(slot); }
    public void cancelGesture() { gesture.get().cancel(); }
    public void openLinkGraph() { commands.openLinkGraph().run(); }
    public void focusIssue(net.methanium.veiled.network.view.cartography.MapEditorIssueView issue) { commands.focusIssue().accept(issue); }
    public void previewAtPlayer() { commands.previewAtPlayer().run(); }
    public void selectPreviewPosition() { input.get().selectPreviewPosition(); inspector.get().hidePanels(); refresh.run(); }
    public void openElementColorPicker(int color, java.util.function.IntConsumer onApply) { commands.openElementColorPicker().accept(color, onApply); }
    public void deleteSelection() { commands.deleteSelection().run(); }
    public boolean selectionRevisionCurrent() { return inspector.get().selectionRevision() == workspace.formDraft(); }
    public void openLinkInspector() { inspector.get().setInspector(Inspector.LINK); }
    public void chooseLinkDestination() { inspector.get().showPages(); refresh.run(); }
    public void useLabelInspector() { inspector.get().setInspector(Inspector.LABEL); }
    public void useDrawingInspector() { inspector.get().setInspector(Inspector.DRAWING); }
    public boolean isEditingLabel(String id) { return inspector.get().inspector() == Inspector.LABEL && (java.util.Objects.equals(tools.selection.id(), id) || java.util.Objects.equals(elements.get().creatingLabelId(), id)); }
    public boolean isEditingLink(String id) { return inspector.get().inspector() == Inspector.LINK && elements.get().selectedHotspot() != null && java.util.Objects.equals(elements.get().selectedHotspot().id(), id); }
    public void centerCanvas(MapPoint point) { viewport.center(point); }
    public boolean arrivalSelecting() { return elements.get().choosingArrival(); }
    public boolean captureSubmissionPending() { return commands.captureSubmissionPending().getAsBoolean(); }
    public void captureRegion() { commands.captureRegion().run(); }
    public void beginCapture(String id, int priority, String name) { commands.beginCapture().call(id, priority, name); }
    public boolean gridVisible() { return viewport.showGrid; }
    public void toggleGrid() { viewport.showGrid = !viewport.showGrid; refresh.run(); }
    public void colorSlot(CartographyPaintSettings.Slot slot, int color) { commands.colorSlot().accept(slot, color); }
    public void assignPalette(String name, int color, CartographyPaintSettings.Slot slot) { commands.assignPalette().call(name, color, slot); }
    public void setEyedropper() { tools.eyedropper = true; }
    public void addGridOpacity() { commands.addGridOpacity().run(); }
    public void finishPolygon() { commands.finishPolygon().run(); }
    public boolean paletteVisible() { return viewport.showPalette; }
    public void setPaletteVisible(boolean visible) { viewport.showPalette = visible; }
}
