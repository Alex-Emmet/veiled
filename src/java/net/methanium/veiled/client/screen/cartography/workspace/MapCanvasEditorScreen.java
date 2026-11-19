package net.methanium.veiled.client.screen.cartography.workspace;
import net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector;
import net.methanium.veiled.client.screen.cartography.support.CartographyColorButton;
import net.methanium.veiled.client.screen.cartography.support.CartographyDocumentSize;
import net.methanium.veiled.client.screen.cartography.support.CartographyEditorJobs;
import net.methanium.veiled.client.screen.cartography.support.CartographyGridOpacitySlider;
import net.methanium.veiled.client.screen.cartography.support.CartographyHeaderActionsScreen;
import net.methanium.veiled.client.screen.cartography.support.CartographyLinksScreen;
import net.methanium.veiled.client.screen.cartography.support.CartographyReferenceMarker;
import net.methanium.veiled.client.screen.cartography.support.CartographyWorkspaceLayout;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.cartography.viewer.CartographyViewSource;
import net.methanium.veiled.client.screen.cartography.editor.MapEditorScreen;

import net.methanium.veiled.client.editor.*;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.*;
import java.util.function.Predicate;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.CartographyEditClient;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.client.screen.cartography.workspace.MapCanvasToolController.Tool;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Pages, drawing, links and geographic setup share one canvas and one inspector. */
public final class MapCanvasEditorScreen extends CartographyEditorPanel {
    private final CartographyPaintSettings paint = new CartographyPaintSettings();
    private final MapCanvasToolController tools = new MapCanvasToolController(paint);
    private final CartographyEditorJobs jobs = new CartographyEditorJobs(net.minecraft.client.Minecraft.getInstance());
    private final CartographyGeometryPreviewController geometryPreview = new CartographyGeometryPreviewController(
        jobs, this, this::source, message -> this.error = message, this::refreshWidgets);
    private final CartographyCanvasRenderer canvasRenderer = new CartographyCanvasRenderer();
    private final CartographyPageList pages = new CartographyPageList();
    private CartographyWorkspaceLayout layout;
    private MapCanvasTransform transform;
    private final Map<String, MapCanvasTransform> transforms = new HashMap<>();
    private String transformedPage;
    private boolean configured, rebuildPages;
    private ClientMapEditorState.CartographyStatus seenStatus;
    private long seenRevision = -1;
    private CartographyEditClient.SubmissionTicket pendingSecondCapture;
    private final CartographyInspectorFormHost formHost = new CartographyInspectorFormHost(
        (draft, key, initial, limit, valid) -> this.inspectorWidgets.addInspectorField(draft, key, initial, limit, valid), this::submitTracked, this::setInspectorError, this::refreshWidgets);
    private final CartographyInspectorWidgets inspectorWidgets = new CartographyInspectorWidgets(formHost, this::addRenderableWidget);
    private final CartographyInspectorAdapter inspectorHost = new CartographyInspectorAdapter(ClientMapEditorState.cartographyWorkspace(), new CartographyInspectorAdapter.Port() {
        public void caption(String text) { inspectorWidgets.caption(text); }
        public void action(String key, Runnable callback) { inspectorWidgets.action(key, callback); }
        public void actionLiteral(String text, Runnable callback) { inspectorWidgets.actionLiteral(text, callback); }
        public void checked(Runnable callback) { MapCanvasEditorScreen.this.checked(callback); }
        public void rebuild() { refreshWidgets(); }
        public boolean submitAction(MapEditorAction action) { return MapCanvasEditorScreen.this.submitAction(action); }
        public void confirmAction(String key, MapEditorAction action) { confirm(key, action); }
        public MapPage page() { return source(); }
        public EditBox localField(String key, String initial, int maxLength, Predicate<String> validator) { return inspectorWidgets.localField(key, initial, maxLength, validator); }
        public String value(String key) { return MapCanvasEditorScreen.this.value(key); }
        public int number(String key) { return MapCanvasEditorScreen.this.number(key); }
        public boolean creatingPage() { return inspectorController.creatingPage(); }
        public void confirmDiscard(Runnable confirmed) {
            minecraft.gui.setScreen(new ConfirmScreen(yes -> {
                if (yes) confirmed.run();
                minecraft.gui.setScreen(MapCanvasEditorScreen.this);
            }, Component.translatable("screen.veiled.cartography.local_drafts"), Component.translatable("screen.veiled.cartography.discard_draft_confirm")) {
                @Override public boolean isPauseScreen() { return false; }
            });
        }
        public void removePage(MapPage page) { pageRemoval.removePage(page); }
        public boolean hasIncomingLinks(String pageId) { return !pageRemoval.incomingLinks(pageId).isEmpty(); }
        public void inspectIncomingLinks(MapPage page) { pageRemoval.inspectIncomingLinks(page); }
        public void startRedirect(MapPage page) { inspectorController.beginRedirect(page.id()); refreshWidgets(); }
        public void startCopy() { inspectorController.startCopy(); refreshWidgets(); }
        public void setNewPageId(String pageId) { inspectorController.pageCreationSubmitted(pageId); }
        public String brushDiameter() { return brushDiameterBox == null ? Integer.toString(paint.diameter()) : brushDiameterBox.getValue(); }
        public void startWorldBrush(MapEditorAction action) { if (commit(action)) { acceptingWorldBrush = false; returnTo(null); minecraft.gui.setScreen(null); } }
        public void openColorPicker(CartographyPaintSettings.Slot slot) { MapCanvasEditorScreen.this.openColorPicker(slot); }
        public void cancelGesture() { MapCanvasEditorScreen.this.cancelGesture(); }
        public void openLinkGraph() {
            minecraft.gui.setScreen(new CartographyLinksScreen(MapCanvasEditorScreen.this, (pageId, hotspotId) -> {
                ClientMapEditorState.cartographyFocus().direct(ClientMapEditorState.view(),
                    new CartographyIssueTarget(pageId, hotspotId == null ? "" : hotspotId, hotspotId == null ? "page" : "hotspots"));
            }));
        }
        public void focusIssue(net.methanium.veiled.network.view.cartography.MapEditorIssueView issue) { MapCanvasEditorScreen.this.focusIssue(issue); }
        public void previewAtPlayer() { input.openPreviewAtPlayer(MapCanvasEditorScreen.this); }
        public void selectPreviewPosition() { input.selectPreviewPosition(); inspectorController.hidePanels(); refreshWidgets(); }
        public void openElementColorPicker(int color, java.util.function.IntConsumer onApply) { minecraft.gui.setScreen(new MapColorPickerScreen(MapCanvasEditorScreen.this, color, onApply)); }
        public void deleteSelection() { MapCanvasEditorScreen.this.deleteSelection(); }
        public boolean selectionRevisionCurrent() { return inspectorController.selectionRevision() == documentRevision(); }
        public void openLinkInspector() { inspectorController.setInspector(Inspector.LINK); }
        public void chooseLinkDestination() { inspectorController.showPages(); refreshWidgets(); }
        public void useLabelInspector() { inspectorController.setInspector(Inspector.LABEL); }
        public void useDrawingInspector() { inspectorController.setInspector(Inspector.DRAWING); }
        public boolean isEditingLabel(String id) { return inspectorController.inspector() == Inspector.LABEL && (Objects.equals(tools.selection.id(), id) || Objects.equals(elementInspector.creatingLabelId(), id)); }
        public boolean isEditingLink(String id) { return inspectorController.inspector() == Inspector.LINK && elementInspector.selectedHotspot() != null && Objects.equals(elementInspector.selectedHotspot().id(), id); }
        public void centerCanvas(MapPoint point) { var bounds = layout.canvas(); transform = transform.center(point, (bounds.left() + bounds.right()) / 2.0, (bounds.top() + bounds.bottom()) / 2.0); }
        public boolean arrivalSelecting() { return elementInspector.choosingArrival(); }
        public boolean captureSubmissionPending() { return pendingSecondCapture != null; }
        public void captureRegion() { MapCanvasEditorScreen.this.captureRegion(); }
        public void beginCapture(String id, int priority, String name) {
            ClientMapEditorState.capturedRegion(id, source().id(), priority);
            ClientMapEditorState.capturedRegionName(name);
            if (minecraft.player != null) ClientMapEditorState.capturedRegionCorner(minecraft.player.blockPosition());
            inspectorWidgets.resetScroll(); minecraft.gui.setScreen(null);
        }
        public boolean gridVisible() { return showGrid; }
        public void toggleGrid() { showGrid = !showGrid; refreshWidgets(); }
        public void colorSlot(CartographyPaintSettings.Slot slot, int color) {
            var bounds = layout.inspector(); int y = inspectorWidgets.row();
            Component label = Component.translatable(slot == CartographyPaintSettings.Slot.PRIMARY ? "screen.veiled.cartography.primary_color" : "screen.veiled.cartography.secondary_color");
            inspectorWidgets.addRow(new CartographyColorButton(bounds.left() + 6, y, bounds.width() - 12, color, label, () -> openColorPicker(slot)));
        }
        public void assignPalette(String name, int color, CartographyPaintSettings.Slot slot) { MapCanvasEditorScreen.this.assignPalette(name, color, slot); }
        public void setEyedropper() { tools.eyedropper = true; }
        public void addGridOpacity() {
            var bounds = layout.inspector(); int y = inspectorWidgets.row();
            inspectorWidgets.addRow(new CartographyGridOpacitySlider(bounds.left() + 6, y, bounds.width() - 12, 20, gridOpacity, value -> gridOpacity = value));
        }
        public void finishPolygon() { MapCanvasEditorScreen.this.finishPolygon(); }
        public boolean paletteVisible() { return showPalette; }
        public void setPaletteVisible(boolean visible) { showPalette = visible; }
    }, formHost, geometryPreview, tools, paint);
    private final CartographyPageInspector pageInspector = new CartographyPageInspector(inspectorHost.pageUi());
    private final CartographyWorldBrushInspector worldBrushInspector = new CartographyWorldBrushInspector(inspectorHost.pageUi());
    private final CartographySettingsInspector settingsInspector = new CartographySettingsInspector(inspectorHost.pageUi());
    private final CartographyElementInspector elementInspector = new CartographyElementInspector(inspectorHost.elementUi());
    private final CartographyProjectionInspector projectionInspector = new CartographyProjectionInspector(inspectorHost.projectionUi());
    private final CartographyRegionInspector regionInspector = new CartographyRegionInspector(inspectorHost.regionUi());
    private final CartographyDrawingInspector drawingInspector = new CartographyDrawingInspector(inspectorHost.drawingUi());
    private final CartographyInputAdapter input = new CartographyInputAdapter(ClientMapEditorState.cartographyWorkspace(), new CartographyInputAdapter.Port() {
        public MapPage page() { return MapCanvasEditorScreen.this.page(); }
        public MapPage source() { return MapCanvasEditorScreen.this.source(); }
        public MapCanvasTransform transform() { return transform; }
        public void transform(MapCanvasTransform value) { transform = value; }
        public CartographyWorkspaceLayout layout() { return layout; }
        public Inspector inspector() { return inspectorController.inspector(); }
        public boolean showPages() { return inspectorController.showingPages(); }
        public boolean brushFocused() { return brushDiameterBox != null && getFocused() == brushDiameterBox; }
        public boolean fieldFocused() { return getFocused() instanceof EditBox; }
        public boolean outsideBrush(double x, double y) { return x < brushDiameterBox.getX() || x >= brushDiameterBox.getX() + brushDiameterBox.getWidth()
            || y < brushDiameterBox.getY() || y >= brushDiameterBox.getY() + brushDiameterBox.getHeight(); }
        public void clearFocus() { setFocused(null); }
        public void applyBrushDiameter() { MapCanvasEditorScreen.this.applyBrushDiameter(); }
        public void setInspector(Inspector value) { inspectorController.setInspector(value); }
        public void refresh() { refreshWidgets(); }
        public void cancelGesture() { MapCanvasEditorScreen.this.cancelGesture(); }
        public void deleteSelection() { MapCanvasEditorScreen.this.deleteSelection(); }
        public void checked(Runnable action) { MapCanvasEditorScreen.this.checked(action); }
        public boolean commit(MapEditorAction action) { return MapCanvasEditorScreen.this.commit(action); }
        public void error(String message) { error = message; }
        public void previewAt(MapPoint point) {
            var world = page().projection().unproject(point);
            input.openPreview(new CartographyViewSource.WorldPosition(world.x(), minecraft.player == null ? 0 : minecraft.player.getY(),
                world.z(), minecraft.player == null ? 0 : minecraft.player.getYRot()), MapCanvasEditorScreen.this);
        }
        public void openReference(CartographyReferenceMarker marker) {
            ClientMapEditorState.select(marker.target()); minecraft.gui.setScreen(ClientMapEditorState.panel());
        }
        public void confirmPageWindow(MapPageWindow window, boolean discardOutside) { MapCanvasEditorScreen.this.confirmPageWindow(window, discardOutside); }
        public void finishPolygon() { MapCanvasEditorScreen.this.finishPolygon(); }
        public MapPage overlayPage(MapPage page, boolean labels, boolean links) { return MapCanvasEditorScreen.this.overlayPage(page, true, labels, links); }
    }, tools, paint, jobs, pages, inspectorWidgets, pageInspector, regionInspector, projectionInspector, elementInspector, settingsInspector);
    private final CartographyInspectorController inspectorController = new CartographyInspectorController(
        this::source, formHost, tools, elementInspector, regionInspector, projectionInspector, new CartographyInspectorController.Navigation() {
            public long documentRevision() { return MapCanvasEditorScreen.this.documentRevision(); }
            public void documentRevision(long revision) { MapCanvasEditorScreen.this.documentRevision(revision); }
            public void resetScroll() { inspectorWidgets.resetScroll(); }
            public void clearError() { error = ""; }
            public void refresh() { refreshWidgets(); }
            public void cancelGesture() { MapCanvasEditorScreen.this.cancelGesture(); }
            public void syncTransform() { MapCanvasEditorScreen.this.syncTransform(); }
            public void centerCanvas(MapPoint point) {
                if (layout != null) transform = transform.center(point, (layout.canvas().left() + layout.canvas().right()) / 2.0,
                    (layout.canvas().top() + layout.canvas().bottom()) / 2.0);
            }
            public void confirmRedirect(String pageId, String destinationId) { pageRemoval.confirmRedirect(pageId, destinationId); }
            public void commit(MapEditorAction action) { MapCanvasEditorScreen.this.commit(action); }
            public void confirm(String key, MapEditorAction action) { MapCanvasEditorScreen.this.confirm(key, action); }
        });
    private final CartographyWorkspaceRenderer workspaceRenderer = new CartographyWorkspaceRenderer(canvasRenderer, pages,
        inspectorWidgets, tools, paint, settingsInspector, pageInspector, elementInspector, regionInspector, projectionInspector);
    private boolean showPalette;
    private int gridOpacity = 48;
    private boolean showGrid = true;
    private WorldXZ pendingWorldFocus;
    private String error = "";
    private final CartographyCanvasToolbar toolbar = new CartographyCanvasToolbar(new CartographyCanvasToolbar.Port() {
        public <T extends net.minecraft.client.gui.components.AbstractWidget> T add(T widget) { return addRenderableWidget(widget); }
        public net.minecraft.client.gui.Font font() { return font; }
        public void close() { onClose(); }
        public void commit(MapEditorAction action) { MapCanvasEditorScreen.this.commit(action); }
        public void save(MapEditorAction action) { MapCanvasEditorScreen.this.save(action); }
        public void fit() { if (page() != null) transform = MapCanvasEditorScreen.this.fit(); }
        public void more() { openHeaderActions(); }
        public void drafts() { openLocalDrafts(); }
        public boolean sizeFailed() { return documentSize.failed(); }
        public void retrySize() { documentSize.retry(); refreshWidgets(); }
        public Tool selectedTool() { return tools.tool; }
        public void selectTool(Tool tool) { cancelGesture(); tools.selectTool(tool); inspectorController.setInspector(Inspector.DRAWING); }
        public void brushDiameter(int x) { addBrushDiameterControl(x); }
        public boolean showPages() { return inspectorController.showingPages(); }
        public boolean showInspector() { return inspectorController.showingInspector(); }
        public Inspector inspector() { return inspectorController.inspector(); }
        public void pages() { inspectorController.showPages(); refreshWidgets(); }
        public void inspector(Inspector tab) { inspectorController.setInspector(tab); }
        public CartographyPageList pageList() { return pages; }
        public UiRect pageBounds() { return layout.pages(); }
        public MapPage source() { return MapCanvasEditorScreen.this.source(); }
        public boolean choosingDestination() { return elementInspector.choosingDestination(); }
        public String destinationPageId() { return elementInspector.destinationPageId(); }
        public boolean choosingCopy() { return inspectorController.choosingCopy(); }
        public boolean choosingRedirect() { return inspectorController.choosingRedirect(); }
        public String deletingPageId() { return inspectorController.deletingPageId(); }
        public void choosePage(String id) { inspectorController.choosePage(id); }
        public void rebuildPages() { rebuildPages = true; }
        public void newPage() { inspectorController.newPage(); }
    });
    private EditBox brushDiameterBox;
    private net.methanium.veiled.network.payload.cartography.WorldBrushStatePayload seenBrush;
    private boolean acceptingWorldBrush;
    private final CartographyDocumentSize documentSize = new CartographyDocumentSize(jobs,
        message -> error = message, () -> rebuildPages = true);
    private boolean disposed;

    public MapCanvasEditorScreen() { this(null); }
    public void focusIssue(net.methanium.veiled.network.view.cartography.MapEditorIssueView issue) {
        ClientMapEditorState.cartographyFocus().issue(ClientMapEditorState.view(), issue);
    }
    public void focusWorldTarget(net.methanium.veiled.map.authoring.target.EditorTarget target) {
        var view = ClientMapEditorState.view();
        if (view == null || !ClientMapEditorState.cartographyReady()) return;
        var region = net.methanium.veiled.client.editor.cartography.CartographyFocus.worldTarget(view, target);
        if (region == null) return;
        pendingWorldFocus = new WorldXZ(region.x(), region.z());
        ClientMapEditorState.cartographyPage(MapPageResolver.resolveOnOpen(ClientMapEditorState.cartography(),
            ClientMapEditorState.cartographyPage(), region.x(), region.y(), region.z()));
        inspectorController.showDrawingAndPages();
    }

    public static boolean isCartographyEditor(Screen screen) { return screen instanceof CartographyEditorPanel; }
    public MapCanvasEditorScreen(Screen back) {
        super("screen.veiled.cartography.title", back);
        if (ClientMapEditorState.capturedRegionId() != null) {
            ClientMapEditorState.cartographyPage(ClientMapEditorState.capturedRegionPage()); inspectorController.openCapturedRegion();
        }
    }
    public void resumeRegionCapture() {
        ClientMapEditorState.cartographyPage(ClientMapEditorState.capturedRegionPage());
        regionInspector.resumeCapture(ClientMapEditorState.capturedRegionId());
        inspectorController.resumeRegionCapture();
    }
    private MapPage source() {
        var book = ClientMapEditorState.cartography(); return book == null ? null : book.page(ClientMapEditorState.cartographyPage());
    }
    private MapPage page() {
        var book = ClientMapEditorState.cartography();
        return elementInspector.canvasPage(book, source());
    }
    private MapCanvasTransform fit() {
        var page = page(); var bounds = layout.canvas();
        return MapCanvasTransform.fit(page.width(), page.height(), bounds.left(), bounds.top(), bounds.width(), bounds.height());
    }
    @Override protected void init() {
        var previous = layout;
        layout = CartographyWorkspaceLayout.calculate(width, height, inspectorController.showingPages(), inspectorController.showingInspector());
        if (previous != null && !previous.canvas().equals(layout.canvas())) {
            double dx = (layout.canvas().left() + layout.canvas().right() - previous.canvas().left() - previous.canvas().right()) / 2.0;
            double dy = (layout.canvas().top() + layout.canvas().bottom() - previous.canvas().top() - previous.canvas().bottom()) / 2.0;
            if (transform != null) transform = transform.pan(dx, dy);
            transforms.replaceAll((id, saved) -> saved.pan(dx, dy));
        }
        inspectorWidgets.clear(); brushDiameterBox = null;
        var view = ClientMapEditorState.view(); if (view == null) return;
        configured = view.cartography().configured();
        toolbar.build(width, height, configured, !formHost.forms().dirtyKeys().isEmpty(), view);
        if (!configured || ClientMapEditorState.cartography() == null || source() == null) return;
        inspectorController.initialize(view.cartography().revision());
        if (layout.inspector() != null) {
            buildInspector();
            var focusedField = inspectorWidgets.focusedField();
            if (focusedField != null) setFocused(focusedField);
        }
        syncTransform();
        if (pendingWorldFocus != null) {
            var projected = source().projection().project(pendingWorldFocus.x(), pendingWorldFocus.z());
            transform = transform.center(projected, (layout.canvas().left() + layout.canvas().right()) / 2.0,
                (layout.canvas().top() + layout.canvas().bottom()) / 2.0);
            pendingWorldFocus = null;
        }
    }
    private void refreshWidgets() {
        inspectorWidgets.rememberFocus(getFocused());
        rebuildWidgets();
    }
    private void syncTransform() {
        if (page() == null) return;
        if (!page().id().equals(transformedPage)) {
            if (transform != null && transformedPage != null) transforms.put(transformedPage, transform);
            transform = transforms.get(page().id()); transformedPage = page().id();
        }
        if (transform == null) transform = fit();
    }
    private MapPage overlayPage(MapPage page, boolean paint, boolean labels, boolean links) {
        long revision = ClientMapEditorState.view() == null ? -1 : ClientMapEditorState.view().cartography().revision();
        return canvasRenderer.visiblePage(page, revision, settingsInspector, paint, labels, links);
    }

    private void openLocalDrafts() {
        minecraft.gui.setScreen(new CartographyFormDraftsScreen(this, formHost.forms(), inspectorController::describeForm, this::returnToForm));
    }
    private void openHeaderActions() {
        minecraft.gui.setScreen(new CartographyHeaderActionsScreen(this, () -> {
            minecraft.gui.setScreen(this);
            if (page() != null) transform = fit();
        }, this::openLocalDrafts));
    }
    private void returnToForm(CartographyEditorForms.FormKey key) {
        inspectorController.returnToForm(key);
        minecraft.gui.setScreen(this);
        refreshWidgets();
    }
    private void save(MapEditorAction action) {
        if (formHost.forms().anyConflicted()) {
            error = Component.translatable("screen.veiled.cartography.form_conflict").getString();
            return;
        }
        if (ClientMapEditorState.hasMapEditorFieldConflicts()) {
            error = Component.translatable("screen.veiled.cartography.map_editor_conflict").getString();
            return;
        }
        if (ClientMapEditorState.hasPendingMapEditorFields()) {
            error = Component.translatable("screen.veiled.cartography.map_editor_pending").getString();
            return;
        }
        if (formHost.forms().anyDirty()) {
            error = Component.translatable("screen.veiled.cartography.apply_before_save").getString();
            return;
        }
        if (geometryPreview.resizeAnalysis() || tools.filling() || !tools.pixels().isEmpty() || !tools.polygon.isEmpty() || projectionInspector.calibrating()
                || regionInspector.dragging()) {
            error = Component.translatable("screen.veiled.cartography.finish_gesture_before_save").getString();
            return;
        }
        commit(action);
    }
    private final CartographyPageRemoval pageRemoval = new CartographyPageRemoval(
        this, message -> error = message, this::refreshWidgets, this::commit, this::confirm);
    private void setInspectorError(String message) { error = message; }
    private String value(String key) { return formHost.values().get("screen.veiled.cartography." + key); }
    private int number(String key) { return Integer.parseInt(value(key)); }
    private double decimal(String key) { return Double.parseDouble(value(key)); }
    private static boolean integer(String text) { try { Integer.parseInt(text); return true; } catch (NumberFormatException failure) { return false; } }
    private static boolean finite(String text) { try { return Double.isFinite(Double.parseDouble(text)); } catch (NumberFormatException failure) { return false; } }
    private static boolean color(String text) { return MapColorPickerScreen.valid(text); }
    private void checked(Runnable action) {
        try { action.run(); error = ""; }
        catch (VeiledOperationException failure) { error = failure.messages().getFirst().getString(); }
        catch (IllegalArgumentException failure) { error = failure.getMessage() == null ? Component.translatable("screen.veiled.cartography.invalid_input").getString() : failure.getMessage(); }
    }
    private boolean submitAction(MapEditorAction action) {
        boolean workspaceAction = action instanceof MapEditorAction.CreateMap || action instanceof MapEditorAction.Undo
            || action instanceof MapEditorAction.Redo || action instanceof MapEditorAction.Save || action instanceof MapEditorAction.SaveDraft;
        if (!ClientMapEditorState.cartographyReady() && !workspaceAction) return false;
        return submitTracked(action) != null;
    }

    private boolean commit(MapEditorAction action) { return submitAction(action); }

    private void buildInspector() {
        var bounds = layout.inspector(); inspectorWidgets.begin(bounds, font);
        formHost.beginBindings();
        switch (inspectorController.inspector()) {
            case DRAWING -> {
                drawingInspector.build(bounds);
            }
            case PAGE -> pageInspector.build(inspectorController.creatingPage() ? CartographyPageInspector.PageMode.CREATE : CartographyPageInspector.PageMode.EDIT);
            case LABEL -> elementInspector.buildLabel();
            case LINK -> elementInspector.buildLink();
            case PROJECTION -> projectionInspector.build();
            case REGIONS -> regionInspector.build();
            case SETTINGS -> settingsInspector.build();
            case WORLD_BRUSH -> worldBrushInspector.build();
        }
        for (var binding : formHost.conflictedBindings()) {
            inspectorWidgets.conflict(binding.key(), binding::baseline, binding.revision(),
                () -> { if (inspectorController.inspector() == Inspector.PROJECTION) projectionInspector.reset(); },
                this::acceptInspectorBaseline, () -> {});
        }
        if (inspectorController.formConflict()) {
            inspectorWidgets.conflict(inspectorController.formKey(inspectorController.inspector(), inspectorController.inspectedPageId()), inspectorController::inspectorObject,
                ClientMapEditorState.view().cartography().revision(),
                () -> { if (inspectorController.inspector() == Inspector.PROJECTION) projectionInspector.reset(); },
                this::acceptInspectorBaseline,
                () -> { inspectorController.reopenInspectorDraft(ClientMapEditorState.view().cartography().revision()); });
        }
        inspectorWidgets.finish();
    }

    private void acceptInspectorBaseline(Object baseline) {
        inspectorController.acceptBaseline(baseline, documentRevision());
        error = "";
        refreshWidgets();
    }

    private void openColorPicker(CartographyPaintSettings.Slot slot) {
        int initial = paint.color(slot);
        minecraft.gui.setScreen(new MapColorPickerScreen(this, initial, selected -> {
            paint.setColor(slot, selected);
            paint.setActive(slot);
            refreshWidgets();
        }, slot));
    }

    private void assignPalette(String name, int color, CartographyPaintSettings.Slot slot) {
        paint.setColor(slot, color);
        paint.setActive(slot);
        refreshWidgets();
    }

    private void confirmPageWindow(MapPageWindow window, boolean discardOutside) {
        var page = source();
        var form = formHost.fields().bind(new CartographyEditorForms.FormKey(page.id(), "PAGE_WINDOW", null),
            page, ClientMapEditorState.view().cartography().revision());
        geometryPreview.confirmPageWindow(window, discardOutside, form);
    }

    private void captureRegion() {
        checked(() -> {
            String id = ClientMapEditorState.capturedRegionId();
            if (id == null || pendingSecondCapture != null) return;
            pendingSecondCapture = submitTracked(new MapEditorAction.CaptureMapCorner(
                ClientMapEditorState.capturedRegionPage(), id, false,
                ClientMapEditorState.capturedRegionPriority(), ClientMapEditorState.capturedRegionName()));
        });
    }

    private void confirm(String key, MapEditorAction action) {
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) commit(action); minecraft.gui.setScreen(this);
        }, Component.translatable(key), Component.translatable(action instanceof MapEditorAction.CopyMapDrawing ? "screen.veiled.cartography.confirm_replace" : "screen.veiled.cartography.confirm_delete")) {
            @Override public boolean isPauseScreen() { return false; }
        });
    }

    private void cancelGesture() {
        geometryPreview.cancel();
        tools.cancel(jobs);
        input.cancelCapture();
        regionInspector.cancelGesture();
        ClientMapEditorState.pendingStroke(List.of());
    }
    private void applyBrushDiameter() {
        if (brushDiameterBox == null) return;
        String input = brushDiameterBox.getValue();
        if (integer(input) && Integer.parseInt(input) >= 1 && Integer.parseInt(input) <= 16) {
            paint.setDiameter(Integer.parseInt(input));
            formHost.values().put("screen.veiled.cartography.brush_diameter", input);
            error = "";
        } else error = Component.translatable("screen.veiled.cartography.brush_diameter_invalid").getString();
    }
    private void addBrushDiameterControl(int x) {
        var box = new EditBox(font, x, 32, 48, 20, Component.translatable("screen.veiled.cartography.brush_diameter"));
        box.setMaxLength(2);
        box.setValue(Integer.toString(paint.diameter()));
        box.setResponder(value -> {
            formHost.values().put("screen.veiled.cartography.brush_diameter", value);
            box.setTextColor(integer(value) && Integer.parseInt(value) >= 1 && Integer.parseInt(value) <= 16 ? 0xFFE0E0E0 : 0xFFFF8888);
        });
        box.setTooltip(Tooltip.create(Component.translatable("screen.veiled.cartography.brush_diameter")));
        brushDiameterBox = addRenderableWidget(box);
    }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        return input.keyPressed(event) || super.keyPressed(event);
    }
    @Override public void tick() {
        super.tick(); var view = ClientMapEditorState.view(); if (view == null) return;
        if (documentSize.sessionChanged(view.sessionId())) {
            cancelGesture();
            jobs.cancelAll();
            documentSize.reset();
        }
        var appliedWindow = geometryPreview.applyPendingPageWindow();
        if (appliedWindow != null && transform != null) {
            transform = transform.pan(appliedWindow.left() * transform.scale(), appliedWindow.top() * transform.scale());
        }
        documentSize.tick(view);
        var brush = net.methanium.veiled.client.editor.ClientWorldBrushState.get();
        if (brush != seenBrush) {
            if ((brush == null) != (seenBrush == null)) rebuildPages = true;
            seenBrush = brush;
        }
        if (brush == null) acceptingWorldBrush = false;
        boolean editable = !view.saving() && !CartographyEditClient.pending() && (!configured || ClientMapEditorState.cartographyReady());
        if (formHost.tick()) {
            if (formHost.takeRejected()) error = Component.translatable("screen.veiled.cartography.apply_rejected").getString();
            rebuildPages = true;
        }
        if (pendingSecondCapture != null) {
            var status = CartographyEditClient.status(pendingSecondCapture);
            if (status == CartographyEditClient.SubmissionStatus.ACCEPTED) {
                ClientMapEditorState.capturedRegion(null, null, 0);
                pendingSecondCapture = null;
                rebuildPages = true;
            } else if (status == CartographyEditClient.SubmissionStatus.REJECTED) {
                ClientMapEditorState.capturedRegion(null, null, 0);
                pendingSecondCapture = null;
                error = Component.translatable("screen.veiled.cartography.apply_rejected").getString();
                rebuildPages = true;
            }
        }
        toolbar.update(view, editable, formHost.forms().anyDirty(), formHost.forms().anyConflicted(), hasActiveGesture());
        if (ClientMapEditorState.cartographyReady()) documentRevision(view.draftRevision());
        if (ClientMapEditorState.cartographyReady() && source() == null) {
            ClientMapEditorState.cartographyPage(ClientMapEditorState.cartography().basePageId());
            inspectorController.handleMissingPage(); rebuildPages = true;
        }
        inspectorController.observeSelection(documentRevision());
        if (ClientMapEditorState.cartographyReady()) {
            var target = ClientMapEditorState.cartographyFocus().take(view);
            if (target != null) inspectorController.focusTarget(target);
        }
        if (seenStatus != ClientMapEditorState.cartographyStatus()) { seenStatus = ClientMapEditorState.cartographyStatus(); rebuildPages = true; }
        inspectorController.selectCreatedPage();
        if (seenRevision != view.cartography().revision() && (!view.cartography().configured() || ClientMapEditorState.cartographyReady())) {
            cancelGesture(); seenRevision = view.cartography().revision();
            inspectorController.reconcile(view.cartography().revision(), documentRevision());
            geometryPreview.cancel();
            rebuildPages = true;
        }
        if (configured != view.cartography().configured()) {
            documentRevision(view.draftRevision()); inspectorController.resetForConfigurationChange(); rebuildPages = true;
        }
        if (page() != null && !page().id().equals(transformedPage)) {
            cancelGesture();
            geometryPreview.cancel();
            syncTransform(); rebuildPages = true;
        }
        if (brush != null && !acceptingWorldBrush && ClientMapEditorState.cartographyReady()
                && !view.saving() && !CartographyEditClient.pending()) {
            acceptingWorldBrush = submit(new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.FINISH));
        }
        if (rebuildPages) {
            // Keep keyboard focus while rebuilding a filtered list.
            boolean searchFocused = getFocused() instanceof EditBox box && !inspectorWidgets.contains(box);
            rebuildPages = false; refreshWidgets();
            if (searchFocused) for (var child : children()) if (child instanceof EditBox box && !inspectorWidgets.contains(box)) { setFocused(box); break; }
        }
    }
    private boolean hasActiveGesture() {
        return geometryPreview.resizeAnalysis() || tools.filling() || !tools.pixels().isEmpty() || !tools.polygon.isEmpty() || projectionInspector.calibrating()
            || regionInspector.dragging() || tools.eyedropper || elementInspector.choosingArrival()
            || elementInspector.choosingDestination() || inspectorController.choosingCopy() || inspectorController.choosingRedirect()
            || input.selectingPreviewPosition();
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return input.mouseClicked(event, doubleClick) || super.mouseClicked(event, doubleClick);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        Boolean handled = input.mouseDragged(event, dx, dy);
        return handled != null ? handled : super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        Boolean handled = input.mouseReleased(event);
        return handled != null ? handled : super.mouseReleased(event);
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return input.mouseScrolled(x, y, horizontal, vertical) || super.mouseScrolled(x, y, horizontal, vertical);
    }
    private void deleteSelection() {
        tools.deleteSelection(source(), this::commit, () -> { elementInspector.clearLink(); inspectorController.setInspector(Inspector.DRAWING); });
    }
    private void finishPolygon() {
        tools.finishPolygon(source(), hotspot -> elementInspector.openLink(source(), hotspot), message -> error = message);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        MapCanvasRenderer.beginFrame();
        if (layout == null) return;
        if (configured) syncTransform();
        var frame = new CartographyWorkspaceRenderer.Frame(width, height, layout, configured, page(), source(), transform,
            editorSession, ClientMapEditorState.view(), minecraft.player, inspectorController.inspector(), inspectorController.selectionRevision(), documentRevision(),
            showGrid, gridOpacity, inspectorController.choosingCopy(), inspectorController.choosingRedirect(), error, input.selectingPreviewPosition(), inspectorController.formConflict(),
            formHost.forms().anyDirty(), documentSize.bytes());
        workspaceRenderer.render(graphics, font, mouseX, mouseY, frame,
            () -> super.extractRenderState(graphics, mouseX, mouseY, delta));
    }
    public void dispose() {
        if (disposed) return;
        disposed = true;
        cancelGesture();
        geometryPreview.dispose();
        documentSize.dispose();
        jobs.close();
    }
    @Override public void onClose() {
        cancelGesture();
        jobs.cancelAll();
        geometryPreview.cancel();
        documentSize.cancel();
        super.onClose();
    }
}
