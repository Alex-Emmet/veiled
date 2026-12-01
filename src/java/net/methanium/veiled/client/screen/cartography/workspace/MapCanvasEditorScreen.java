package net.methanium.veiled.client.screen.cartography.workspace;
import net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector;
import net.methanium.veiled.client.editor.cartography.ClientEditorRaster;
import net.methanium.veiled.client.screen.cartography.support.CartographyColorButton;
import net.methanium.veiled.client.screen.cartography.support.CartographyEditorJobs;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec;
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
import net.methanium.veiled.map.validation.MapCompilationException;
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
    private final CartographyPageList pages = new CartographyPageList(ClientMapEditorState::cartographyHeaders);
    private final CartographyViewport viewport = new CartographyViewport();
    private boolean configured, rebuildPages;
    private ClientMapEditorState.CartographyStatus seenStatus;
    private long seenRevision = -1;
    private long seenHeaderGeneration;
    private CartographyEditClient.SubmissionTicket pendingSecondCapture;
    private final CartographyInspectorFormHost formHost = new CartographyInspectorFormHost(
        (draft, key, initial, limit, valid) -> this.inspectorWidgets.addInspectorField(draft, key, initial, limit, valid), this::submitTracked, this::setInspectorError, this::refreshWidgets);
    private final CartographyInspectorWidgets inspectorWidgets = new CartographyInspectorWidgets(formHost, this::addRenderableWidget);
    private final CartographyInspectorAdapter inspectorHost = new CartographyInspectorAdapter(new CartographyInspectorPort(inspectorWidgets, viewport, tools, () -> this.elementInspector,
        ClientMapEditorState.cartographyWorkspace(), () -> this.inspectorController, () -> this.pageRemoval,
        () -> this.gesture, () -> this.input, this::refreshWidgets, new CartographyInspectorPort.Commands(
            (callback) -> { MapCanvasEditorScreen.this.checked(callback); },
            () -> { refreshWidgets(); },
            (action) -> { return MapCanvasEditorScreen.this.submitAction(action); },
            (key, action) -> { confirm(key, action); },
            (key) -> { return MapCanvasEditorScreen.this.value(key); },
            (key) -> { return MapCanvasEditorScreen.this.number(key); },
            (confirmed) -> {
            minecraft.gui.setScreen(new ConfirmScreen(yes -> {
                if (yes) confirmed.run();
                minecraft.gui.setScreen(MapCanvasEditorScreen.this);
            }, Component.translatable("screen.veiled.cartography.local_drafts"), Component.translatable("screen.veiled.cartography.discard_draft_confirm")) {
                @Override public boolean isPauseScreen() { return false; }
            });
        },
            () -> { return this.brushDiameterBox == null ? Integer.toString(paint.diameter()) : this.brushDiameterBox.getValue(); },
            (action) -> { if (commit(action)) { this.acceptingWorldBrush = false; returnTo(null); minecraft.gui.setScreen(null); } },
            (slot) -> { MapCanvasEditorScreen.this.openColorPicker(slot); },
            () -> {
            minecraft.gui.setScreen(new CartographyLinksScreen(MapCanvasEditorScreen.this, (pageId, hotspotId) -> {
                ClientMapEditorState.cartographyFocus().direct(ClientMapEditorState.view(),
                    new CartographyIssueTarget(pageId, hotspotId == null ? "" : hotspotId, hotspotId == null ? "page" : "hotspots"));
            }));
        },
            (issue) -> { MapCanvasEditorScreen.this.focusIssue(issue); },
            () -> { this.input.openPreviewAtPlayer(MapCanvasEditorScreen.this); },
            (color, onApply) -> { minecraft.gui.setScreen(new MapColorPickerScreen(MapCanvasEditorScreen.this, color, onApply)); },
            () -> { MapCanvasEditorScreen.this.deleteSelection(); },
            () -> { return this.pendingSecondCapture != null; },
            () -> { MapCanvasEditorScreen.this.captureRegion(); },
            (id, priority, name) -> {
            ClientMapEditorState.capturedRegion(id, source().id(), priority);
            ClientMapEditorState.capturedRegionName(name);
            if (minecraft.player != null) ClientMapEditorState.capturedRegionCorner(minecraft.player.blockPosition());
            inspectorWidgets.resetScroll(); minecraft.gui.setScreen(null);
        },
            (slot, color) -> {
            var bounds = viewport.layout.inspector(); int y = inspectorWidgets.row();
            Component label = Component.translatable(slot == CartographyPaintSettings.Slot.PRIMARY ? "screen.veiled.cartography.primary_color" : "screen.veiled.cartography.secondary_color");
            inspectorWidgets.addRow(new CartographyColorButton(bounds.left() + 6, y, bounds.width() - 12, color, label, () -> openColorPicker(slot)));
        },
            (name, color, slot) -> { MapCanvasEditorScreen.this.assignPalette(name, color, slot); },
            () -> {
            var bounds = viewport.layout.inspector(); int y = inspectorWidgets.row();
            inspectorWidgets.addRow(new CartographyGridOpacitySlider(bounds.left() + 6, y, bounds.width() - 12, 20, viewport.gridOpacity, value -> viewport.gridOpacity = value));
        },
            () -> { MapCanvasEditorScreen.this.finishPolygon(); })), formHost, geometryPreview, tools, paint);
    private final CartographyPageInspector pageInspector = new CartographyPageInspector(inspectorHost.pageUi());
    private final CartographyWorldBrushInspector worldBrushInspector = new CartographyWorldBrushInspector(inspectorHost.pageUi());
    private final CartographySettingsInspector settingsInspector = new CartographySettingsInspector(inspectorHost.pageUi());
    private final CartographyElementInspector elementInspector = new CartographyElementInspector(inspectorHost.elementUi());
    private final CartographyProjectionInspector projectionInspector = new CartographyProjectionInspector(inspectorHost.projectionUi());
    private final CartographyRegionInspector regionInspector = new CartographyRegionInspector(inspectorHost.regionUi());
    private final CartographyDrawingInspector drawingInspector = new CartographyDrawingInspector(inspectorHost.drawingUi());
    private final CartographyInputAdapter input = new CartographyInputAdapter(ClientMapEditorState.cartographyWorkspace(), new CartographyEditorInputPort(viewport, elementInspector, () -> this.inspectorController,
        () -> this.gesture, () -> this.brushDiameterBox, this::getFocused,
        new CartographyEditorInputPort.Commands(() -> setFocused(null), this::applyBrushDiameter, this::refreshWidgets,
            this::deleteSelection, this::checked, this::commit, message -> this.error = message, point -> {
                var world = page().projection().unproject(point);
                this.input.openPreview(new CartographyViewSource.WorldPosition(world.x(), minecraft.player == null ? 0 : minecraft.player.getY(),
                    world.z(), minecraft.player == null ? 0 : minecraft.player.getYRot()), this);
            }, marker -> { ClientMapEditorState.select(marker.target()); minecraft.gui.setScreen(ClientMapEditorState.panel()); },
            this::confirmPageWindow, this::finishPolygon, (page, labels, links) -> overlayPage(page, true, labels, links))), tools, paint, jobs, pages, inspectorWidgets, pageInspector, regionInspector, projectionInspector, elementInspector, settingsInspector);
    private final CartographyGestureController gesture = new CartographyGestureController(
        geometryPreview, tools, jobs, () -> this.input, regionInspector);
    private final CartographyInspectorController inspectorController = new CartographyInspectorController(
        this::source, formHost, tools, elementInspector, regionInspector, projectionInspector, new CartographyInspectorNavigation(
            ClientMapEditorState.cartographyWorkspace(), inspectorWidgets, gesture, () -> this.pageRemoval,
            () -> this.error = "", this::refreshWidgets, this::syncTransform, viewport::center, this::commit, this::confirm));
    private final CartographyWorkspaceRenderer workspaceRenderer = new CartographyWorkspaceRenderer(canvasRenderer, pages,
        inspectorWidgets, tools, paint, settingsInspector, pageInspector, elementInspector, regionInspector, projectionInspector);
    private WorldXZ pendingWorldFocus;
    private String error = "";
    private final CartographyCanvasToolbar toolbar = new CartographyCanvasToolbar(new CartographyCanvasToolbar.Port() {
        public <T extends net.minecraft.client.gui.components.AbstractWidget> T add(T widget) { return addRenderableWidget(widget); }
        public net.minecraft.client.gui.Font font() { return font; }
        public void close() { onClose(); }
        public void commit(MapEditorAction action) { MapCanvasEditorScreen.this.commit(action); }
        public void save(MapEditorAction action) { MapCanvasEditorScreen.this.save(action); }
        public void fit() { if (page() != null) viewport.transform = MapCanvasEditorScreen.this.fit(); }
        public void more() { openHeaderActions(); }
        public void drafts() { openLocalDrafts(); }
        public boolean diagnosticsFailed() { return ClientMapEditorState.cartographyDiagnosticsFailed(); }
        public void retryDiagnostics() { ClientMapEditorState.retryCartography(); refreshWidgets(); }
        public Tool selectedTool() { return tools.tool; }
        public void selectTool(Tool tool) { gesture.cancel(); tools.selectTool(tool); inspectorController.setInspector(Inspector.DRAWING); }
        public void brushDiameter(int x) { addBrushDiameterControl(x); }
        public boolean showPages() { return inspectorController.showingPages(); }
        public boolean showInspector() { return inspectorController.showingInspector(); }
        public Inspector inspector() { return inspectorController.inspector(); }
        public void pages() { inspectorController.showPages(); refreshWidgets(); }
        public void inspector(Inspector tab) { inspectorController.setInspector(tab); }
        public CartographyPageList pageList() { return pages; }
        public UiRect pageBounds() { return viewport.layout.pages(); }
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
    private UUID workspaceSession;
    private boolean diagnosticsFailed;
    private EditorCartographyPagesCodec.Metadata cartographyMetadata;
    private long seenLinkGeneration;
    private long seenRegionGeneration;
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
        ClientMapEditorState.resolveCartographyPosition(ClientMapEditorState.cartographyPage(), region.x(), region.y(), region.z(), this, position -> {
            pendingWorldFocus = new WorldXZ(region.x(), region.z());
            ClientMapEditorState.cartographyPage(position.resolvedPage());
            inspectorController.showDrawingAndPages();
            refreshWidgets();
        });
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
    public ClientEditorRaster.Demand cartographyRasterDemand() {
        var page = page();
        return page == null || viewport.transform == null || viewport.layout == null ? null
            : new ClientEditorRaster.Demand(page.id(), page.width(), page.height(), viewport.transform, viewport.layout.canvas());
    }

    private MapPage source() {
        return ClientMapEditorState.cartographySelectedPage();
    }
    private MapPage page() {
        var book = ClientMapEditorState.cartography();
        return elementInspector.canvasPage(book, source());
    }
    private MapCanvasTransform fit() {
        var page = page(); var bounds = viewport.layout.canvas();
        return MapCanvasTransform.fit(page.width(), page.height(), bounds.left(), bounds.top(), bounds.width(), bounds.height());
    }
    @Override protected void init() {
        viewport.resize(width, height, inspectorController.showingPages(), inspectorController.showingInspector());
        inspectorWidgets.clear(); brushDiameterBox = null;
        var view = ClientMapEditorState.view(); if (view == null) return;
        configured = view.cartography().configured();
        toolbar.build(width, height, configured, !formHost.forms().dirtyKeys().isEmpty(), view);
        if (!configured || ClientMapEditorState.cartography() == null || source() == null) return;
        inspectorController.initialize(ClientMapEditorState.cartographyContentRevision());
        if (viewport.layout.inspector() != null) {
            buildInspector();
            var focusedField = inspectorWidgets.focusedField();
            if (focusedField != null) setFocused(focusedField);
        }
        syncTransform();
        if (pendingWorldFocus != null) {
            var projected = source().projection().project(pendingWorldFocus.x(), pendingWorldFocus.z());
            viewport.transform = viewport.transform.center(projected, (viewport.layout.canvas().left() + viewport.layout.canvas().right()) / 2.0,
                (viewport.layout.canvas().top() + viewport.layout.canvas().bottom()) / 2.0);
            pendingWorldFocus = null;
        }
    }
    private void refreshWidgets() {
        inspectorWidgets.rememberFocus(getFocused());
        rebuildWidgets();
    }
    private void syncTransform() { viewport.sync(page(), this::fit); }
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
            if (page() != null) viewport.transform = fit();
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
        catch (net.methanium.veiled.map.persistence.MapStorageException failure) { var view = net.methanium.veiled.network.ActionFailureProjector.project(failure); error = Component.translatable(view.messageKey(), view.arguments().toArray()).getString(); }
        catch (MapCompilationException failure) { var issue = failure.issues().getFirst(); error = Component.translatable(issue.translationKey(), issue.arguments().toArray()).getString(); }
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
        var bounds = viewport.layout.inspector(); inspectorWidgets.begin(bounds, font);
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
                ClientMapEditorState.cartographyContentRevision(),
                () -> { if (inspectorController.inspector() == Inspector.PROJECTION) projectionInspector.reset(); },
                this::acceptInspectorBaseline,
                () -> { inspectorController.reopenInspectorDraft(ClientMapEditorState.cartographyContentRevision()); });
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
            page, ClientMapEditorState.cartographyContentRevision());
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
        if (workspaceSession != null && !workspaceSession.equals(view.sessionId())) {
            gesture.cancel();
            jobs.cancelAll();
        }
        var appliedWindow = geometryPreview.applyPendingPageWindow();
        if (appliedWindow != null && viewport.transform != null) {
            viewport.transform = viewport.transform.pan(appliedWindow.left() * viewport.transform.scale(), appliedWindow.top() * viewport.transform.scale());
        }
        workspaceSession = view.sessionId();
        var metadata = ClientMapEditorState.cartographyMetadata();
        if (diagnosticsFailed != ClientMapEditorState.cartographyDiagnosticsFailed() || cartographyMetadata != metadata) {
            diagnosticsFailed = ClientMapEditorState.cartographyDiagnosticsFailed();
            cartographyMetadata = metadata;
            rebuildPages = true;
        }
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
        long headerGeneration = ClientMapEditorState.cartographyHeaderGeneration();
        if (headerGeneration != seenHeaderGeneration) {
            seenHeaderGeneration = headerGeneration;
            rebuildPages = true;
        }
        long regionGeneration = ClientMapEditorState.cartographyRegionGeneration();
        if (regionGeneration != seenRegionGeneration) {
            seenRegionGeneration = regionGeneration;
            if (inspectorController.inspector() == Inspector.REGIONS) rebuildPages = true;
        }
        long linkGeneration = ClientMapEditorState.cartographyLinkGeneration();
        if (linkGeneration != seenLinkGeneration) {
            seenLinkGeneration = linkGeneration;
            if (inspectorController.inspector() == Inspector.PAGE) rebuildPages = true;
        }
        if (inspectorController.observeSelection(documentRevision()) || settingsInspector.categoriesChanged()) rebuildPages = true;
        if (ClientMapEditorState.cartographyReady()) {
            inspectorController.resumeFocus();
            var target = ClientMapEditorState.cartographyFocus().take(view);
            if (target != null) inspectorController.focusTarget(target);
        }
        if (seenStatus != ClientMapEditorState.cartographyStatus()) { seenStatus = ClientMapEditorState.cartographyStatus(); rebuildPages = true; }
        inspectorController.selectCreatedPage();
        if (reconcileCartography(view)) rebuildPages = true;
        if (configured != view.cartography().configured()) {
            documentRevision(view.draftRevision()); inspectorController.resetForConfigurationChange(); rebuildPages = true;
        }
        if (viewport.pageChanged(page())) {
            gesture.cancel();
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
    private boolean reconcileCartography(net.methanium.veiled.network.view.cartography.MapEditorView view) {
        if (view == null || seenRevision == view.cartography().revision()
                || view.cartography().configured() && !ClientMapEditorState.cartographyReady()) return false;

        gesture.cancel();
        seenRevision = view.cartography().revision();
        if (ClientMapEditorState.cartographyReady()) documentRevision(view.draftRevision());
        inspectorController.reconcile(seenRevision, documentRevision());
        return true;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (reconcileCartography(ClientMapEditorState.view())) refreshWidgets();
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
        tools.finishPolygon(source(), hotspot -> elementInspector.openLink(source(), hotspot, false), message -> error = message);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        MapCanvasRenderer.beginFrame();
        if (viewport.layout == null) return;
        if (configured) syncTransform();
        var frame = new CartographyWorkspaceRenderer.Frame(width, height, viewport.layout, configured, page(), source(), viewport.transform,
            editorSession, ClientMapEditorState.view(), minecraft.player, inspectorController.inspector(), inspectorController.selectionRevision(), documentRevision(),
            viewport.showGrid, viewport.gridOpacity, inspectorController.choosingCopy(), inspectorController.choosingRedirect(), error, input.selectingPreviewPosition(), inspectorController.formConflict(),
            formHost.forms().anyDirty());
        workspaceRenderer.render(graphics, font, mouseX, mouseY, frame,
            () -> super.extractRenderState(graphics, mouseX, mouseY, delta));
    }
    public void dispose() {
        if (disposed) return;
        disposed = true;
        gesture.cancel();
        geometryPreview.dispose();
        jobs.close();
    }
    @Override public void onClose() {
        gesture.cancel();
        jobs.cancelAll();
        geometryPreview.cancel();
        super.onClose();
    }
    @Override public void removed() {
        tools.cancelFill(jobs);
        geometryPreview.cancel();
        ClientMapEditorState.pauseCartographyRaster();
        super.removed();
    }
}
