package net.methanium.veiled.client.screen;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.*;
import java.util.function.Predicate;
import net.methanium.veiled.client.ClientMapEditorState;
import net.methanium.veiled.client.CartographyEditClient;
import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.map.cartography.*;
import net.methanium.veiled.server.VeiledOperationException;
import net.methanium.veiled.client.screen.MapCanvasToolController.Tool;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Pages, drawing, links and geographic setup share one canvas and one inspector. */
public final class MapCanvasEditorScreen extends CartographyEditorPanel {
    private enum Inspector { DRAWING, PAGE, LABEL, LINK, PROJECTION, REGIONS, SETTINGS, WORLD_BRUSH }
    private final CartographyPaintSettings paint = new CartographyPaintSettings();
    private final MapCanvasToolController tools = new MapCanvasToolController(paint);
    private final CartographyEditorJobs jobs = new CartographyEditorJobs(net.minecraft.client.Minecraft.getInstance());
    private final LetterPaperRenderer paper = new LetterPaperRenderer();
    private final CartographyPageList pages = new CartographyPageList();
    private final CartographyPageInspector pageInspector = new CartographyPageInspector(new PageInspectorUi());
    private final CartographyWorldBrushInspector worldBrushInspector = new CartographyWorldBrushInspector(new PageInspectorUi());
    private final CartographySettingsInspector settingsInspector = new CartographySettingsInspector(new PageInspectorUi());
    private final CartographyElementInspector elementInspector = new CartographyElementInspector(new ElementInspectorUi());
    private final CartographyProjectionInspector projectionInspector = new CartographyProjectionInspector(new ProjectionUi());
    private final CartographyRegionInspector regionInspector = new CartographyRegionInspector(new RegionUi());
    private final CartographyDrawingInspector drawingInspector = new CartographyDrawingInspector(new DrawingUi());
    private CartographyWorkspaceLayout layout;
    private MapCanvasTransform transform;
    private final Map<String, MapCanvasTransform> transforms = new HashMap<>();
    private String transformedPage;
    private Inspector inspector = Inspector.DRAWING;
    private boolean showPages, showInspector = true, panning, chooseCopy, chooseRedirect;
    private boolean configured, rebuildPages;
    private ClientMapEditorState.CartographyStatus seenStatus;
    private long seenRevision = -1, selectionRevision = -1;
    private CartographyEditClient.SubmissionTicket pendingSecondCapture;
    private String newPageId;
    private boolean creatingPage;
    private final CartographyEditorForms forms = new CartographyEditorForms();
    private final CartographyFormSubmissions formSubmissions = new CartographyFormSubmissions(CartographyEditClient::status);
    private CartographyEditorForms.FormDraft currentFormDraft;
    private Map<String, String> values = new HashMap<>();
    private Object inspectedObject;
    private String inspectedPageId;
    private boolean formConflict;
    private boolean showPalette;
    private int gridOpacity = 48;
    private boolean showGrid = true;
    private final CartographyEditorOverlays overlays = new CartographyEditorOverlays();
    private boolean selectingPreviewPosition;
    private WorldXZ pendingWorldFocus;
    private net.methanium.veiled.network.view.MapEditorIssueView pendingIssue;
    private final List<Caption> captions = new ArrayList<>();
    private final List<EditBox> fields = new ArrayList<>();
    private final List<FieldValidation> validations = new ArrayList<>();
    private record FieldValidation(EditBox box, Predicate<String> valid, String message, int y) {}
    private record Caption(String text, int x, int y, int color) {}
    private int row, inspectorScroll, inspectorContentHeight;
    private String error = "";
    private Button undo, redo, save, saveDraft;
    private EditBox brushDiameterBox;
    private boolean eyedropper;
    private net.methanium.veiled.network.payload.cartography.WorldBrushStatePayload seenBrush;
    private boolean acceptingWorldBrush;
    private java.util.concurrent.atomic.AtomicBoolean fillCancellation;
    private boolean resizeAnalysis;
    private record PendingPageWindow(UUID session, long revision, String pageId, MapPageWindow window, int width, int height, MapProjection projection) {}
    private PendingPageWindow pendingPageWindow;
    private final CartographySizeBudget sizeBudget = new CartographySizeBudget();
    private static final String TASK_FILL = "fill";
    private static final String TASK_RESIZE = "resize";
    private static final String TASK_PAGE_WINDOW = "page_window";
    private static final String TASK_DOCUMENT_SIZE = "document_size";
    private record EditorWorkContext(UUID sessionId, long draftRevision, long cartographyRevision, String pageId) {}
    private long sizeCalculationRevision = -1;
    private long sizeCalculationPendingRevision = -1;
    private long sizeBytes = -1;
    private boolean sizeCalculationPending;
    private boolean sizeCalculationFailed;
    private boolean disposed;

    public MapCanvasEditorScreen() { this(null); }
    public void focusIssue(net.methanium.veiled.network.view.MapEditorIssueView issue) { pendingIssue = issue; }
    public void focusWorldTarget(net.methanium.veiled.map.EditorTarget target) {
        var view = ClientMapEditorState.view();
        if (view == null || !ClientMapEditorState.cartographyReady()) return;
        var region = switch (target.kind()) {
            case DAY_SPAWN -> view.daySpawn();
            case MEETING_AREA -> view.meetingArea();
            case HOUSE -> target.index() < view.slots().size() ? view.slots().get(target.index()).house() : null;
            case SEAT -> target.index() < view.slots().size() ? view.slots().get(target.index()).seat() : null;
            case EXECUTION -> target.index() < view.executionPositions().size() ? view.executionPositions().get(target.index()) : null;
        };
        if (region == null) return;
        pendingWorldFocus = new WorldXZ(region.x(), region.z());
        ClientMapEditorState.cartographyPage(MapPageResolver.resolveOnOpen(ClientMapEditorState.cartography(),
            ClientMapEditorState.cartographyPage(), region.x(), region.y(), region.z()));
        inspector = Inspector.DRAWING; showPages = showInspector = true;
    }

    private void focusPendingIssue() {
        var issue = pendingIssue;
        var target = issue.cartography();
        if (target == null) target = CartographyIssueTarget.resolve(ClientMapEditorState.cartography(), issue.path());
        pendingIssue = null;
        if (target == null || ClientMapEditorState.cartography().page(target.pageId()) == null) { setInspector(Inspector.SETTINGS); return; }
        cancelGesture(); ClientMapEditorState.cartographyPage(target.pageId());
        tools.selection.id = target.objectId();
        regionInspector.selectRegion(target.objectId());
        switch (target.section()) {
            case "hotspots" -> {
                var hotspot = tools.selection.hotspot(source());
                if (hotspot != null) elementInspector.openLink(source(), hotspot); else setInspector(Inspector.PAGE);
            }
            case "drawing.elements" -> setInspector(tools.selection.element(source()) == null ? Inspector.PAGE : Inspector.LABEL);
            case "worldRegions" -> setInspector(Inspector.REGIONS);
            case "projection" -> setInspector(Inspector.PROJECTION);
            case "settings" -> setInspector(Inspector.SETTINGS);
            default -> setInspector(Inspector.PAGE);
        }
        syncTransform();
        var element = tools.selection.element(source()); var hotspot = tools.selection.hotspot(source());
        var region = source().worldRegions().stream().filter(candidate -> candidate.id().equals(regionInspector.selectedRegionId())).findFirst().orElse(null);
        MapPoint center = hotspot != null ? MapPolygons.interiorPoint(hotspot.polygon()) : element instanceof MapElement.Label label ? label.position()
            : region != null ? source().projection().project((region.minX() + (double) region.maxX()) / 2, (region.minZ() + (double) region.maxZ()) / 2) : null;
        if (center != null && layout != null) transform = transform.center(center, (layout.canvas().left() + layout.canvas().right()) / 2.0, (layout.canvas().top() + layout.canvas().bottom()) / 2.0);
    }

    private Object inspectorObject() {
        var page = source(); if (page == null) return null;
        return switch (inspector) {
            case PAGE -> List.of(page.displayName(), page.width(), page.height());
            case PROJECTION -> page.projection();
            case REGIONS -> page.worldRegions().stream().filter(region -> region.id().equals(regionInspector.selectedRegionId())).findFirst();
            case LABEL -> List.of(Optional.ofNullable(tools.selection.element(page)), page.width(), page.height());
            case LINK -> {
                var target = ClientMapEditorState.cartography().page(elementInspector.destinationPageId());
                MapHotspot selected = elementInspector.selectedHotspot();
                yield List.of(page.hotspots().stream().filter(hotspot -> selected != null && hotspot.id().equals(selected.id())).findFirst(),
                    page.width(), page.height(), target == null ? -1 : target.width(), target == null ? -1 : target.height());
            }
            case SETTINGS -> { var book = ClientMapEditorState.cartography(); yield List.of(book.basePageId(), book.automaticPageSelection(), book.fallback()); }
            case WORLD_BRUSH -> "world_brush";
            case DRAWING -> "drawing";
        };
    }
    public static boolean isCartographyEditor(Screen screen) { return screen instanceof CartographyEditorPanel; }
    public MapCanvasEditorScreen(Screen back) {
        super("screen.veiled.cartography.title", back);
        if (ClientMapEditorState.capturedRegionId() != null) {
            ClientMapEditorState.cartographyPage(ClientMapEditorState.capturedRegionPage()); inspector = Inspector.REGIONS;
        }
    }
    public void resumeRegionCapture() {
        ClientMapEditorState.cartographyPage(ClientMapEditorState.capturedRegionPage());
        regionInspector.resumeCapture(ClientMapEditorState.capturedRegionId());
        cancelGesture(); inspector = Inspector.REGIONS; inspectorScroll = 0;
        elementInspector.clearLink(); chooseCopy = false;
        showPages = false; showInspector = true;
    }
    private MapPage source() {
        var book = ClientMapEditorState.cartography(); return book == null ? null : book.page(ClientMapEditorState.cartographyPage());
    }
    private EditorWorkContext captureContext(String pageId) {
        var view = ClientMapEditorState.view();
        return new EditorWorkContext(view.sessionId(), view.draftRevision(), view.cartography().revision(), pageId);
    }
    private UUID jobsSession;
    private boolean stillCurrent(EditorWorkContext expected) {
        var view = ClientMapEditorState.view();
        return view != null
            && view.sessionId().equals(expected.sessionId())
            && view.draftRevision() == expected.draftRevision()
            && view.cartography().revision() == expected.cartographyRevision()
            && (expected.pageId() == null || Objects.equals(ClientMapEditorState.cartographyPage(), expected.pageId()));
    }
    private MapPage page() {
        var book = ClientMapEditorState.cartography();
        return elementInspector.canvasPage(book, source());
    }
    private MapCanvasTransform fit() {
        var page = page(); var bounds = layout.canvas();
        return MapCanvasTransform.fit(page.width(), page.height(), bounds.left() + 8, bounds.top() + 8, Math.max(1, bounds.width() - 16), Math.max(1, bounds.height() - 16));
    }
    @Override protected void init() {
        var previous = layout;
        layout = CartographyWorkspaceLayout.calculate(width, height, showPages, showInspector);
        if (previous != null && !previous.canvas().equals(layout.canvas())) {
            double dx = (layout.canvas().left() + layout.canvas().right() - previous.canvas().left() - previous.canvas().right()) / 2.0;
            double dy = (layout.canvas().top() + layout.canvas().bottom() - previous.canvas().top() - previous.canvas().bottom()) / 2.0;
            if (transform != null) transform = transform.pan(dx, dy);
            transforms.replaceAll((id, saved) -> saved.pan(dx, dy));
        }
        captions.clear(); fields.clear(); validations.clear(); brushDiameterBox = null;
        var view = ClientMapEditorState.view(); if (view == null) return;
        configured = view.cartography().configured();
        var toolbar = CartographyToolbarLayout.calculate(width, !forms.dirtyKeys().isEmpty());
        toolbarButton("gui.veiled.back", toolbar.back(), this::onClose);
        undo = toolbarButton("screen.veiled.map_editor.undo", toolbar.undo(), () -> commit(new MapEditorAction.UndoCartography()));
        redo = toolbarButton("screen.veiled.map_editor.redo", toolbar.redo(), () -> commit(new MapEditorAction.RedoCartography()));
        if (toolbar.overflow()) toolbarButton("screen.veiled.cartography.more_actions", toolbar.fitOrMore(), this::openHeaderActions);
        else toolbarButton("screen.veiled.map.fit", toolbar.fitOrMore(), () -> { if (page() != null) transform = fit(); });
        saveDraft = toolbarButton("screen.veiled.cartography.save_draft", toolbar.saveDraft(), () -> save(new MapEditorAction.SaveDraft()));
        save = toolbarButton("screen.veiled.cartography.publish", toolbar.publish(), () -> save(new MapEditorAction.Save()));
        if (toolbar.localDrafts() != null) toolbarButton("screen.veiled.cartography.local_drafts", toolbar.localDrafts(), this::openLocalDrafts);
        undo.setTooltip(Tooltip.create(Component.translatable("screen.veiled.map_editor.undo")));
        if (ClientMapEditorState.cartographyStatus() == ClientMapEditorState.CartographyStatus.FAILED)
            button("screen.veiled.cartography.retry", width - 100, height - 24, 94, ClientMapEditorState::retryCartography);
        if (sizeCalculationFailed)
            button("screen.veiled.cartography.retry", width - 198, height - 24, 94, () -> {
                sizeCalculationFailed = false;
                sizeCalculationRevision = -1;
                rebuildWidgets();
            });
        if (!configured) {
            button("screen.veiled.cartography.create", width / 2 - 90, height / 2, 180, () -> commit(new MapEditorAction.CreateMap())); return;
        }
        int toolWidth = Math.min(42, (width - 30) / Tool.values().length), toolX = 6;
        Tool[][] groups = {{Tool.DRAW, Tool.ERASER, Tool.LINE, Tool.OUTLINE, Tool.RECTANGLE, Tool.FILL}, {Tool.SELECT, Tool.TEXT}, {Tool.HOTSPOT, Tool.POLYGON}, {Tool.PAN}};
        for (var group : groups) {
            for (var candidate : group) {
                addRenderableWidget(new MapToolButton(toolX, toolWidth - 2, candidate, candidate == tools.tool, () -> {
                    cancelGesture(); tools.selectTool(candidate); setInspector(Inspector.DRAWING);
                }));
                toolX += toolWidth;
            }
            toolX += 6;
        }
        if (width >= 560 && configured) addBrushDiameterControl(toolX + 4);
        int navWidth = (width - 12) / 6;
        button("screen.veiled.map.pages", 6, 56, navWidth - 2, () -> { showPages = true; showInspector = false; rebuildWidgets(); }).active = !showPages;
        Inspector[] tabs = {Inspector.PAGE, Inspector.PROJECTION, Inspector.REGIONS, Inspector.SETTINGS, Inspector.WORLD_BRUSH};
        String[] tabKeys = {"page_properties", "calibration_tab", "world_regions", "global_settings", "world_brush_tab"};
        for (int i = 0; i < tabs.length; i++) {
            var tab = tabs[i];
            button("screen.veiled.cartography." + tabKeys[i], 6 + navWidth * (i + 1), 56, navWidth - 2, () -> setInspector(tab))
                .active = !showInspector || showPages || inspector != tab;
        }
        var book = ClientMapEditorState.cartography();
        if (book == null || source() == null) return;
        pages.reorder = elementInspector.choosingDestination() || chooseCopy || chooseRedirect ? null : (id, index) -> commit(new MapEditorAction.MoveMapPage(id, index));
        if (layout.pages() != null) pages.build(layout.pages(), font, book, elementInspector.choosingDestination() ? elementInspector.destinationPageId() : chooseRedirect ? deletingPageId : source().id(),
            CartographyValidationCache.invalidPages(view.sessionId().toString(), view.draftRevision(), book),
            widget -> addRenderableWidget(widget), this::choosePage, () -> rebuildPages = true, this::newPage);
        if (inspectedObject == null) {
            inspectedObject = inspectorObject();
            inspectedPageId = source().id();
        }
        inspectedPageId = source().id();
        openInspectorDraft(view.cartography().revision());
        if (layout.inspector() != null) buildInspector();
        syncTransform();
        if (pendingWorldFocus != null) {
            var projected = source().projection().project(pendingWorldFocus.x(), pendingWorldFocus.z());
            transform = transform.center(projected, (layout.canvas().left() + layout.canvas().right()) / 2.0,
                (layout.canvas().top() + layout.canvas().bottom()) / 2.0);
            pendingWorldFocus = null;
        }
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
        return overlays.visiblePage(page, revision, new CartographyEditorOverlays.Options(
            paint,
            labels,
            links,
            settingsInspector.showReferences(),
            settingsInspector.hiddenLabelCategories()
        ));
    }

    private Button button(String key, int x, int y, int w, Runnable action) {
        var button = addRenderableWidget(Button.builder(Component.translatable(key), ignored -> action.run()).bounds(x, y, Math.max(16, w), 20).build());
        button.setTooltip(Tooltip.create(Component.translatable(key)));
        return button;
    }
    private Button toolbarButton(String key, UiRect bounds, Runnable action) {
        return button(key, bounds.left(), bounds.top(), bounds.width(), action);
    }
    private void openLocalDrafts() {
        minecraft.gui.setScreen(new CartographyFormDraftsScreen(this, forms, this::describeForm, this::returnToForm));
    }
    private void openHeaderActions() {
        minecraft.gui.setScreen(new CartographyHeaderActionsScreen(this, () -> {
            minecraft.gui.setScreen(this);
            if (page() != null) transform = fit();
        }, this::openLocalDrafts));
    }
    private CartographyEditorForms.FormKey formKey(Inspector section, String pageId) {
        String objectId = switch (section) {
            case LABEL -> tools.selection.id;
            case LINK -> elementInspector.selectedHotspot() == null ? null : elementInspector.selectedHotspot().id();
            case REGIONS -> regionInspector.selectedRegionId();
            default -> null;
        };
        return new CartographyEditorForms.FormKey(pageId, section.name(), objectId);
    }
    private void openInspectorDraft(long revision) {
        if (inspector == Inspector.PAGE || inspector == Inspector.LABEL || inspector == Inspector.LINK || inspector == Inspector.REGIONS) {
            currentFormDraft = null;
            values = new HashMap<>();
            formConflict = false;
            return;
        }
        var key = formKey(inspector, inspectedPageId);
        currentFormDraft = forms.open(key, inspectedObject, revision);
        values = currentFormDraft.values();
        formConflict = forms.conflicted(key);
    }
    private String describeForm(CartographyEditorForms.FormKey key) {
        var definition = ClientMapEditorState.cartography();
        var page = key.pageId() == null || definition == null ? null : definition.page(key.pageId());
        String pageName = page == null ? Component.translatable("screen.veiled.cartography.add_page").getString()
            : page.displayName();
        String operationKey = switch (key.section()) {
            case "PAGE_CREATE" -> "draft_page_create";
            case "PAGE_RENAME" -> "draft_page_rename";
            case "PAGE_DIMENSIONS" -> "draft_page_dimensions";
            case "PAGE_WINDOW" -> "draft_page_window";
            case "PROJECTION_CENTER" -> "draft_projection_center";
            case "PROJECTION_CALIBRATION" -> "draft_projection_center";
            case "PROJECTION_COVERAGE" -> "draft_projection_coverage";
            case "PROJECTION_SCALE" -> "draft_projection_scale";
            case "PROJECTION_MANUAL" -> "draft_projection_manual";
            case "LABEL", "LABEL_CREATE" -> "draft_label";
            case "LINK" -> "draft_link";
            case "REGION", "REGION_CREATE" -> "draft_region";
            case "PALETTE" -> "draft_palette";
            default -> "draft_page_rename";
        };
        String operation = Component.translatable("screen.veiled.cartography." + operationKey).getString();
        return pageName + " / " + operation;
    }

    private void returnToForm(CartographyEditorForms.FormKey key) {
        var definition = ClientMapEditorState.cartography();
        if (key.pageId() != null && definition != null && definition.page(key.pageId()) != null)
            ClientMapEditorState.cartographyPage(key.pageId());
        inspector = switch (key.section()) {
            case "PAGE_CREATE", "PAGE_RENAME", "PAGE_DIMENSIONS", "PAGE_WINDOW" -> Inspector.PAGE;
            case "PROJECTION_CENTER", "PROJECTION_CALIBRATION", "PROJECTION_COVERAGE", "PROJECTION_SCALE", "PROJECTION_MANUAL" -> Inspector.PROJECTION;
            case "LABEL", "LABEL_CREATE" -> Inspector.LABEL;
            case "LINK" -> Inspector.LINK;
            case "REGION", "REGION_CREATE" -> Inspector.REGIONS;
            case "PALETTE" -> Inspector.DRAWING;
            default -> Inspector.PAGE;
        };
        if (key.section().equals("PAGE_CREATE")) creatingPage = true;
        if (key.section().equals("REGION_CREATE")) regionInspector.resumeCreate(key.objectId());
        else if (key.section().equals("REGION")) regionInspector.selectRegion(key.objectId());
        if (key.section().equals("LABEL")) tools.selection.id = key.objectId();
        showPages = false;
        showInspector = true;
        minecraft.gui.setScreen(this);
        rebuildWidgets();
    }
    private boolean inspectedTargetMissing() {
        MapPage page = source();
        return switch (inspector) {
            case LABEL -> tools.selection.id != null && tools.selection.element(page) == null;
            case LINK -> elementInspector.replacingLink() && elementInspector.selectedHotspot() != null && (page == null || page.hotspots().stream()
                .noneMatch(hotspot -> hotspot.id().equals(elementInspector.selectedHotspot().id())));
            case REGIONS -> regionInspector.selectedRegionId() != null && (page == null || page.worldRegions().stream().noneMatch(region -> region.id().equals(regionInspector.selectedRegionId())));
            default -> false;
        };
    }
    private class PageInspectorUi implements PageInspectorContext, SettingsInspectorContext, WorldBrushInspectorContext {
        @Override public MapPage page() { return source(); }
        @Override public CartographyDefinition definition() { return ClientMapEditorState.cartography(); }
        @Override public void caption(String text) { MapCanvasEditorScreen.this.caption(text); }
        @Override public void action(String key, Runnable callback) { MapCanvasEditorScreen.this.action(key, callback); }
        @Override public void actionLiteral(String text, Runnable callback) { MapCanvasEditorScreen.this.actionLiteral(text, callback); }
        @Override public EditBox localField(String key, String initial, int maxLength, Predicate<String> validator) {
            return MapCanvasEditorScreen.this.localField(key, initial, maxLength, validator);
        }
        @Override public String value(String key) {
            return key.equals("new_page") ? (creatingPage ? "true" : null) : MapCanvasEditorScreen.this.value(key);
        }
        @Override public int number(String key) { return MapCanvasEditorScreen.this.number(key); }
        @Override public boolean submit(MapEditorAction action) { return commit(action); }
        @Override public CartographyInspectorFields fields() { return MapCanvasEditorScreen.this.inspectorFields; }
        @Override public long cartographyRevision() {
            var current = ClientMapEditorState.view();
            return current == null ? -1 : current.cartography().revision();
        }
        public boolean formDirty(CartographyEditorForms.FormKey key) { return forms.dirty(key); }
        public boolean formPending(CartographyEditorForms.FormKey key) {
            var draft = forms.draft(key);
            return draft != null && draft.pending();
        }
        public void discardForm(CartographyEditorForms.FormKey key) { forms.discard(key); }
        public void confirmDiscard(Runnable confirmed) {
            minecraft.gui.setScreen(new ConfirmScreen(yes -> {
                if (yes) confirmed.run();
                minecraft.gui.setScreen(MapCanvasEditorScreen.this);
            }, Component.translatable("screen.veiled.cartography.local_drafts"),
                Component.translatable("screen.veiled.cartography.discard_draft_confirm")) {
                @Override public boolean isPauseScreen() { return false; }
            });
        }
        @Override public void checked(Runnable callback) { MapCanvasEditorScreen.this.checked(callback); }
        @Override public void rebuild() { rebuildWidgets(); }
        @Override public void confirmResize(MapEditorAction.SetPageDimensions.Mode mode, CartographyInspectorFields.Binding form) {
            MapCanvasEditorScreen.this.confirmResize(mode, form);
        }
        @Override public void confirmPageWindow(MapPageWindow window, boolean discardOutside, CartographyInspectorFields.Binding form) {
            MapCanvasEditorScreen.this.confirmPageWindow(window, discardOutside, form);
        }
        @Override public void removePage(MapPage page) { MapCanvasEditorScreen.this.removePage(page); }
        @Override public boolean hasIncomingLinks(String pageId) { return !incomingLinks(pageId).isEmpty(); }
        @Override public void inspectIncomingLinks(MapPage page) { MapCanvasEditorScreen.this.inspectIncomingLinks(page); }
        @Override public void startRedirect(MapPage page) {
            deletingPageId = page.id(); chooseRedirect = true; showPages = true; showInspector = false; rebuildWidgets();
        }
        @Override public void startCopy() { chooseCopy = true; showPages = true; showInspector = false; rebuildWidgets(); }
        @Override public int pageIndex(MapPage page) { return definition().pages().indexOf(page); }
        @Override public String playerX() { return Double.toString(minecraft.player == null ? 0 : minecraft.player.getX()); }
        @Override public String playerZ() { return Double.toString(minecraft.player == null ? 0 : minecraft.player.getZ()); }
        @Override public void setNewPageId(String pageId) { newPageId = pageId; creatingPage = false; }
        @Override public CartographyPaintSettings paintSettings() { return paint; }
        @Override public String brushDiameter() {
            return brushDiameterBox == null ? Integer.toString(paint.diameter()) : brushDiameterBox.getValue();
        }
        @Override public int playerBlockY() { return minecraft.player == null ? 0 : minecraft.player.blockPosition().getY(); }
        @Override public boolean worldBrushActive() { return net.methanium.veiled.client.ClientWorldBrushState.get() != null; }
        @Override public void startWorldBrush(MapEditorAction action) {
            if (commit(action)) {
                acceptingWorldBrush = false;
                returnTo(null);
                minecraft.gui.setScreen(null);
            }
        }
        @Override public void openBrushColor(CartographyPaintSettings.Slot slot) { openColorPicker(slot); }
        @Override public void clearSelection() { tools.selection.id = null; }
        @Override public void cancelGesture() { MapCanvasEditorScreen.this.cancelGesture(); }
        @Override public void openLinkGraph() {
            minecraft.gui.setScreen(new CartographyLinksScreen(MapCanvasEditorScreen.this, (pageId, hotspotId) -> {
                pendingIssue = new net.methanium.veiled.network.view.MapEditorIssueView(
                    net.methanium.veiled.map.validation.IssueSeverity.WARNING, "", "", List.of(), "cartography", null, null,
                    new CartographyIssueTarget(pageId, hotspotId == null ? "" : hotspotId,
                        hotspotId == null ? "page" : "hotspots"));
            }));
        }
        @Override public List<net.methanium.veiled.network.view.MapEditorIssueView> issues() {
            var view = ClientMapEditorState.view();
            return view == null ? List.of() : view.issues();
        }
        @Override public void focusIssue(net.methanium.veiled.network.view.MapEditorIssueView issue) {
            MapCanvasEditorScreen.this.focusIssue(issue);
        }
        @Override public void confirmAction(String key, MapEditorAction action) { confirm(key, action); }
        @Override public void previewAtPlayer() { MapCanvasEditorScreen.this.previewAtPlayer(); }
        @Override public void selectPreviewPosition() {
            selectingPreviewPosition = true; showPages = showInspector = false; rebuildWidgets();
        }
    }
    private final class ElementInspectorUi extends PageInspectorUi implements CartographyElementInspector.Ui {
        @Override public MapElement selectedElement() { return tools.selection.element(source()); }
        @Override public CartographyEditorForms.FormDraft formDraft(CartographyEditorForms.FormKey key) { return forms.draft(key); }
        @Override public void openColorPicker(int initialColor, java.util.function.IntConsumer onApply) {
            minecraft.gui.setScreen(new MapColorPickerScreen(MapCanvasEditorScreen.this, initialColor, onApply));
        }
        @Override public void deleteSelection() { MapCanvasEditorScreen.this.deleteSelection(); }
        @Override public boolean selectionRevisionCurrent() { return selectionRevision == documentRevision; }
        @Override public void openLinkInspector() { setInspector(Inspector.LINK); }
        @Override public void chooseLinkDestination() { showPages = true; showInspector = false; rebuildWidgets(); }
        @Override public void useLabelInspector() { setInspector(Inspector.LABEL); }
        @Override public void useDrawingInspector() { setInspector(Inspector.DRAWING); }
        @Override public boolean isEditingLabel(String elementId) {
            return inspector == Inspector.LABEL && (Objects.equals(tools.selection.id, elementId)
                || Objects.equals(elementInspector.creatingLabelId(), elementId));
        }
        @Override public boolean isEditingLink(String hotspotId) {
            return inspector == Inspector.LINK && elementInspector.selectedHotspot() != null
                && Objects.equals(elementInspector.selectedHotspot().id(), hotspotId);
        }
    }
    private final class ProjectionUi implements ProjectionInspectorContext {
        @Override public MapPage page() { return source(); }
        @Override public long cartographyRevision() {
            var view = ClientMapEditorState.view();
            return view == null ? -1 : view.cartography().revision();
        }
        @Override public net.methanium.veiled.map.cartography.WorldXZ playerWorld() {
            return minecraft.player == null ? null
                : new net.methanium.veiled.map.cartography.WorldXZ(minecraft.player.getX(), minecraft.player.getZ());
        }
        @Override public void centerCanvas(MapPoint point) {
            var bounds = layout.canvas();
            transform = transform.center(point, (bounds.left() + bounds.right()) / 2.0,
                (bounds.top() + bounds.bottom()) / 2.0);
        }
        @Override public void leaveEditorForCalibration() { minecraft.gui.setScreen(null); }
        @Override public void caption(String text) { MapCanvasEditorScreen.this.caption(text); }
        @Override public void action(String key, Runnable callback) { MapCanvasEditorScreen.this.action(key, callback); }
        @Override public void actionLiteral(String text, Runnable callback) { MapCanvasEditorScreen.this.actionLiteral(text, callback); }
        @Override public void checked(Runnable callback) { MapCanvasEditorScreen.this.checked(callback); }
        @Override public void rebuild() { rebuildWidgets(); }
        @Override public CartographyInspectorFields fields() { return inspectorFields; }
        @Override public boolean submitAction(MapEditorAction action) { return MapCanvasEditorScreen.this.submitAction(action); }
        @Override public void confirmAction(String key, MapEditorAction action) { confirm(key, action); }
    }
    private final class RegionUi implements RegionInspectorContext {
        @Override public MapPage page() { return source(); }
        @Override public CartographyDefinition definition() { return ClientMapEditorState.cartography(); }
        @Override public long cartographyRevision() {
            var view = ClientMapEditorState.view();
            return view == null ? -1 : view.cartography().revision();
        }
        @Override public net.methanium.veiled.map.cartography.WorldXZ playerWorld() {
            return minecraft.player == null ? null
                : new net.methanium.veiled.map.cartography.WorldXZ(minecraft.player.getX(), minecraft.player.getZ());
        }
        @Override public int playerBlockY() { return minecraft.player == null ? 0 : minecraft.player.blockPosition().getY(); }
        @Override public double playerY() { return minecraft.player == null ? 0 : minecraft.player.getY(); }
        @Override public boolean arrivalSelecting() { return elementInspector.choosingArrival(); }
        @Override public boolean capturePending() { return ClientMapEditorState.capturedRegionId() != null; }
        @Override public boolean captureSubmissionPending() { return pendingSecondCapture != null; }
        @Override public String capturedRegionName() { return ClientMapEditorState.capturedRegionName(); }
        @Override public int capturedRegionPriority() { return ClientMapEditorState.capturedRegionPriority(); }
        @Override public void captureSecondCorner() { MapCanvasEditorScreen.this.captureRegion(); }
        @Override public void beginCapture(String id, int priority, String name) {
            ClientMapEditorState.capturedRegion(id, source().id(), priority);
            ClientMapEditorState.capturedRegionName(name);
            if (minecraft.player != null) ClientMapEditorState.capturedRegionCorner(minecraft.player.blockPosition());
            inspectorScroll = 0;
            minecraft.gui.setScreen(null);
        }
        @Override public void leaveEditor() { minecraft.gui.setScreen(null); }
        @Override public void cancelCapture() { ClientMapEditorState.capturedRegion(null, null, 0); rebuildWidgets(); }
        @Override public void caption(String text) { MapCanvasEditorScreen.this.caption(text); }
        @Override public void action(String key, Runnable callback) { MapCanvasEditorScreen.this.action(key, callback); }
        @Override public void actionLiteral(String text, Runnable callback) { MapCanvasEditorScreen.this.actionLiteral(text, callback); }
        @Override public void checked(Runnable callback) { MapCanvasEditorScreen.this.checked(callback); }
        @Override public void rebuild() { rebuildWidgets(); }
        @Override public CartographyInspectorFields fields() { return inspectorFields; }
        @Override public boolean submitAction(MapEditorAction action) { return MapCanvasEditorScreen.this.submitAction(action); }
        @Override public void confirmAction(String key, MapEditorAction action) { confirm(key, action); }
    }
    private final class DrawingUi implements DrawingInspectorContext {
        @Override public CartographyPaintSettings paint() { return paint; }
        @Override public String toolName() { return tools.tool.name().toLowerCase(Locale.ROOT); }
        @Override public boolean gridVisible() { return showGrid; }
        @Override public void toggleGrid() { showGrid = !showGrid; rebuildWidgets(); }
        @Override public void openColorPicker(CartographyPaintSettings.Slot slot) { MapCanvasEditorScreen.this.openColorPicker(slot); }
        @Override public void colorSlot(CartographyPaintSettings.Slot slot, int color) {
            var bounds = layout.inspector();
            int y = row;
            Component label = Component.translatable(slot == CartographyPaintSettings.Slot.PRIMARY
                ? "screen.veiled.cartography.primary_color" : "screen.veiled.cartography.secondary_color");
            var button = addRenderableWidget(new CartographyColorButton(bounds.left() + 6, y,
                bounds.width() - 12, color, label, () -> openColorPicker(slot)));
            button.visible = y >= bounds.top() + 18 && y + 20 <= bounds.bottom() - 4;
            row += 24;
        }
        @Override public void assignPalette(String name, int color, CartographyPaintSettings.Slot slot) {
            MapCanvasEditorScreen.this.assignPalette(name, color, slot);
        }
        @Override public void setEyedropper() { eyedropper = true; }
        @Override public void setPaintSource(CartographyPaintSource source) { paint.setSource(source); }
        @Override public void addGridOpacity() {
            var bounds = layout.inspector();
            int y = row;
            var opacity = addRenderableWidget(new GridOpacitySlider(bounds.left() + 6, y, bounds.width() - 12, 20));
            opacity.visible = y >= bounds.top() + 18 && y + 20 <= bounds.bottom() - 4;
            row += 24;
        }
        @Override public void finishPolygon() { MapCanvasEditorScreen.this.finishPolygon(); }
        @Override public void cancelPolygon() { cancelGesture(); rebuildWidgets(); }
        @Override public boolean polygonPending() { return tools.tool == Tool.POLYGON && !tools.polygon.isEmpty(); }
        @Override public Map<String, Integer> palette() { return ClientMapEditorState.cartography().palette(); }
        @Override public boolean paletteVisible() { return showPalette; }
        @Override public void setPaletteVisible(boolean visible) { showPalette = visible; }
        @Override public long cartographyRevision() {
            var view = ClientMapEditorState.view();
            return view == null ? -1 : view.cartography().revision();
        }
        @Override public void caption(String text) { MapCanvasEditorScreen.this.caption(text); }
        @Override public void action(String key, Runnable callback) { MapCanvasEditorScreen.this.action(key, callback); }
        @Override public void actionLiteral(String text, Runnable callback) { MapCanvasEditorScreen.this.actionLiteral(text, callback); }
        @Override public void checked(Runnable callback) { MapCanvasEditorScreen.this.checked(callback); }
        @Override public void rebuild() { rebuildWidgets(); }
        @Override public CartographyInspectorFields fields() { return inspectorFields; }
        @Override public boolean submitAction(MapEditorAction action) { return MapCanvasEditorScreen.this.submitAction(action); }
        @Override public void confirmAction(String key, MapEditorAction action) { confirm(key, action); }
    }
    private final CartographyInspectorFields inspectorFields = (key, baseline, revision) -> {
        CartographyEditorForms.FormDraft draft = forms.open(key, baseline, revision);
        return new CartographyInspectorFields.Binding() {
            @Override public CartographyEditorForms.FormKey key() { return key; }
            @Override public String value(String name) { return draft.value(name); }
            @Override public int number(String name) { return Integer.parseInt(value(name)); }
            @Override public double decimal(String name) { return Double.parseDouble(value(name)); }
            @Override public Map<String, String> values() { return draft.values(); }
            @Override public boolean pending() { return draft.pending(); }
            @Override public void set(String name, String value) { draft.setValue(name, value); }
            @Override public void field(String translationKey, String initial, int maxLength, Predicate<String> validator) {
                var bounds = layout.inspector();
                MapCanvasEditorScreen.this.fieldAt(draft, translationKey, initial, maxLength, validator,
                    bounds.left() + 6, bounds.width() - 12, row);
                row += 50;
            }
            @Override public boolean apply(MapEditorAction action, Runnable onAccepted) {
                return MapCanvasEditorScreen.this.applyForm(key, action, onAccepted);
            }
        };
    };
    private void save(MapEditorAction action) {
        if (forms.anyConflicted()) {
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
        if (forms.anyDirty()) {
            error = Component.translatable("screen.veiled.cartography.apply_before_save").getString();
            return;
        }
        if (resizeAnalysis || fillCancellation != null || !tools.pixels().isEmpty() || !tools.polygon.isEmpty() || projectionInspector.calibrating()
                || regionInspector.dragging()) {
            error = Component.translatable("screen.veiled.cartography.finish_gesture_before_save").getString();
            return;
        }
        commit(action);
    }
    private void setInspector(Inspector next) {
        var view = ClientMapEditorState.view();
        if (view != null && ClientMapEditorState.cartographyReady()) documentRevision = view.draftRevision();
        if (next != Inspector.PAGE) chooseCopy = false;
        chooseRedirect = false;
        if (next != Inspector.PROJECTION) projectionInspector.cancelCapture();
        String pageId = source() == null ? "" : source().id();
        inspector = next; inspectorScroll = 0;
        error = ""; selectionRevision = documentRevision;
        inspectedPageId = pageId;
        inspectedObject = inspectorObject();
        openInspectorDraft(view == null ? -1 : view.cartography().revision());
        showInspector = true; showPages = false; rebuildWidgets();
    }
    private void choosePage(String id) {
        if (chooseRedirect) {
            chooseRedirect = false; showPages = false; showInspector = true;
            confirmRedirect(deletingPageId, id);
        } else if (elementInspector.choosingDestination()) {
            elementInspector.chooseDestination(id); showPages = false; showInspector = true;
            inspectedObject = inspectorObject();
        } else if (chooseCopy) {
            chooseCopy = false; showPages = false; showInspector = true;
            if (!id.equals(source().id())) {
                var action = new MapEditorAction.CopyMapDrawing(source().id(), id);
                if (source().drawing().pixels().tiles().isEmpty() && source().drawing().elements().isEmpty()) commit(action);
                else confirm("screen.veiled.cartography.copy_drawing", action);
            }
        } else {
            cancelGesture(); projectionInspector.reset();
            ClientMapEditorState.cartographyPage(id); tools.selection.id = null; inspector = Inspector.PAGE;
            showPages = false; showInspector = true;
            inspectedPageId = id; inspectedObject = inspectorObject();
            openInspectorDraft(ClientMapEditorState.view().cartography().revision());
            selectionRevision = documentRevision;
        }
        rebuildWidgets();
    }
    private void newPage() {
        setInspector(Inspector.PAGE);
        creatingPage = true;
        rebuildWidgets();
    }
    private String deletingPageId;
    private void removePage(MapPage page) {
        var book = ClientMapEditorState.cartography();
        if (book.basePageId().equals(page.id())) {
            error = Component.translatable("screen.veiled.cartography.remove_base_page_blocked").getString();
            return;
        }
        if (!incomingLinks(page.id()).isEmpty()) {
            error = Component.translatable("screen.veiled.cartography.remove_page_linked", page.displayName()).getString();
            rebuildWidgets();
            return;
        }
        confirm("screen.veiled.cartography.remove_page", new MapEditorAction.RemovePage(page.id()));
    }
    private List<MapHotspot> incomingLinks(String pageId) {
        return ClientMapEditorState.cartography().pages().stream().filter(page -> !page.id().equals(pageId))
            .flatMap(page -> page.hotspots().stream())
            .filter(hotspot -> hotspot.action() instanceof MapHotspotAction.OpenPage link && link.pageId().equals(pageId)).toList();
    }
    private void inspectIncomingLinks(MapPage page) {
        minecraft.gui.setScreen(new CartographyLinksScreen(this, (pageId, hotspotId) -> {
            if (hotspotId != null) focusIssue(new net.methanium.veiled.network.view.MapEditorIssueView(
                net.methanium.veiled.map.validation.IssueSeverity.WARNING, "", "", List.of(), "cartography", null, null,
                new CartographyIssueTarget(pageId, hotspotId, "hotspots")));
        }, page.displayName()));
    }
    private void confirmRedirect(String pageId, String destinationId) {
        var book = ClientMapEditorState.cartography();
        var removed = book.page(pageId); var destination = book.page(destinationId);
        if (removed == null || destination == null || pageId.equals(destinationId)) return;
        var details = new ArrayList<String>();
        for (var sourcePage : book.pages()) for (var hotspot : sourcePage.hotspots()) {
            if (!(hotspot.action() instanceof MapHotspotAction.OpenPage link) || !link.pageId().equals(pageId)) continue;
            var focus = new MapPoint(Math.clamp(link.focus().x(), 0, destination.width() - 1),
                Math.clamp(link.focus().y(), 0, destination.height() - 1));
            details.add("• " + sourcePage.displayName() + " / " + hotspot.label() + " → " + destination.displayName()
                + " at " + (int) focus.x() + ", " + (int) focus.y());
        }
        Component body = Component.translatable("screen.veiled.cartography.redirect_summary", removed.displayName(), destination.displayName(), details.size())
            .copy().append("\n").append(Component.literal(String.join("\n", details)));
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) commit(new MapEditorAction.RedirectRemovePage(pageId, destinationId));
            minecraft.gui.setScreen(this);
        }, Component.translatable("screen.veiled.cartography.redirect_incoming_links"), body) {
            @Override public boolean isPauseScreen() { return false; }
        });
    }
    private void caption(String text) {
        var bounds = layout.inspector(); captions.add(new Caption(text, bounds.left() + 6, row, 0xFFDCCDA7)); row += 16;
    }
    private void action(String key, Runnable action) {
        var bounds = layout.inspector();
        var button = button(key, bounds.left() + 6, row, bounds.width() - 12, action);
        button.visible = row >= bounds.top() + 18 && row + 20 <= bounds.bottom() - 4; row += 24;
    }
    private EditBox localField(String key, String initial, int limit, Predicate<String> valid) {
        var bounds = layout.inspector();
        var box = fieldAt(null, key, initial, limit, valid, bounds.left() + 6, bounds.width() - 12, row);
        row += 50;
        return box;
    }
    private EditBox fieldAt(CartographyEditorForms.FormDraft draft, String key, String initial, int limit,
            Predicate<String> valid, int x, int width, int y) {
        var bounds = layout.inspector();
        captions.add(new Caption(Component.translatable(key).getString(), x, y, 0xFFDCCDA7));
        if (draft != null) draft.registerField(key, initial);
        var box = new EditBox(font, x, y + 16, width, 18, Component.translatable(key));
        box.setMaxLength(limit);
        if (draft == null) {
            values.putIfAbsent(key, initial);
            box.setValue(values.get(key));
        } else {
            box.setValue(draft.value(key));
            box.setEditable(!draft.pending());
        }
        box.setResponder(value -> {
            if (draft == null) values.put(key, value);
            else draft.setValue(key, value);
            box.setTextColor(valid.test(value) ? 0xFFE0E0E0 : 0xFFFF8888);
        });
        box.setTextColor(valid.test(box.getValue()) ? 0xFFE0E0E0 : 0xFFFF8888);
        box.visible = y + 16 >= bounds.top() + 18 && y + 34 <= bounds.bottom() - 4;
        fields.add(addRenderableWidget(box));
        String message = key.endsWith("color") ? "color_required"
            : key.contains("scale_") || key.contains("shear_") || key.contains("origin_") || key.contains("offset_") ? "number_required"
            : key.endsWith("page_width") || key.endsWith("page_height") ? "dimension_required"
            : key.contains("min_") || key.contains("max_") ? "bounds_required"
            : key.endsWith("priority") ? "integer_required" : "required";
        validations.add(new FieldValidation(box, valid, "screen.veiled.cartography." + message, y + 38));
        box.setTooltip(Tooltip.create(Component.translatable("screen.veiled.cartography." + message)));
        return box;
    }
    private String value(String key) { return values.get("screen.veiled.cartography." + key); }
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

    private boolean applyForm(CartographyEditorForms.FormKey key, MapEditorAction action, Runnable onAccepted) {
        CartographyEditorForms.FormDraft draft = forms.draft(key);
        if (draft == null || draft.pending()) return false;
        if (draft.conflicted() || draft.objectMissing()) {
            error = Component.translatable("screen.veiled.cartography.form_conflict").getString();
            return false;
        }
        if (formSubmissions.pending()) return false;
        if (!ClientMapEditorState.cartographyReady()) return false;
        var ticket = submitTracked(action);
        if (ticket == null) return false;
        forms.beginSubmission(key, ticket);
        if (!formSubmissions.begin(ticket, key, onAccepted)) {
            forms.reject(key);
            return false;
        }
        rebuildWidgets();
        return true;
    }

    private void buildInspector() {
        var bounds = layout.inspector(); row = bounds.top() + 20 - inspectorScroll;
        switch (inspector) {
            case DRAWING -> {
                drawingInspector.build(bounds);
            }
            case PAGE -> pageInspector.build(creatingPage ? CartographyPageInspector.PageMode.CREATE : CartographyPageInspector.PageMode.EDIT);
            case LABEL -> elementInspector.buildLabel();
            case LINK -> elementInspector.buildLink();
            case PROJECTION -> projectionInspector.build();
            case REGIONS -> regionInspector.build();
            case SETTINGS -> settingsInspector.build();
            case WORLD_BRUSH -> worldBrushInspector.build();
        }
        if (formConflict) {
            action("screen.veiled.cartography.keep_local_form", () -> {
                inspectedObject = inspectorObject();
                forms.keepLocal(formKey(inspector, inspectedPageId), inspectedObject, ClientMapEditorState.view().cartography().revision());
                selectionRevision = documentRevision;
                formConflict = false; error = ""; rebuildWidgets();
            });
            action("screen.veiled.cartography.reload_form", () -> {
            if (inspector == Inspector.PROJECTION) projectionInspector.reset();
            inspectedObject = inspectorObject();
            forms.reload(formKey(inspector, inspectedPageId), inspectedObject, ClientMapEditorState.view().cartography().revision());
            openInspectorDraft(ClientMapEditorState.view().cartography().revision());
            selectionRevision = documentRevision; formConflict = false; error = ""; rebuildWidgets();
            });
        }
        inspectorContentHeight = row + inspectorScroll - bounds.top();
    }

    private void openColorPicker(CartographyPaintSettings.Slot slot) {
        int initial = paint.color(slot);
        minecraft.gui.setScreen(new MapColorPickerScreen(this, initial, selected -> {
            paint.setColor(slot, selected);
            paint.setActive(slot);
            rebuildWidgets();
        }, slot));
    }

    private void assignPalette(String name, int color, CartographyPaintSettings.Slot slot) {
        paint.setColor(slot, color);
        paint.setActive(slot);
        rebuildWidgets();
    }

    private void confirmPageWindow(MapPageWindow window, boolean discardOutside) {
        var page = source();
        var form = inspectorFields.bind(new CartographyEditorForms.FormKey(page.id(), "PAGE_WINDOW", null),
            page, ClientMapEditorState.view().cartography().revision());
        confirmPageWindow(window, discardOutside, form);
    }

    private void confirmPageWindow(MapPageWindow window, boolean discardOutside, CartographyInspectorFields.Binding form) {
        if (resizeAnalysis) return;
        var page = source();
        var action = new MapEditorAction.EditPageWindow(page.id(), window, discardOutside);
        var book = ClientMapEditorState.cartography();
        EditorWorkContext context = captureContext(page.id());
        resizeAnalysis = true;
        jobs.submit(TASK_PAGE_WINDOW, () -> {
            var changed = CartographyEdits.editWindow(book, action);
            var next = changed.page(page.id());
            long removedPixels = Math.max(0, paintedCells(page.drawing().pixels()) - paintedCells(next.drawing().pixels()));
            int removedLabels = page.drawing().elements().size() - next.drawing().elements().size();
            int removedHotspots = page.hotspots().size() - next.hotspots().size();
            return Component.translatable("screen.veiled.cartography.page_area_summary", page.width(), page.height(), next.width(), next.height(),
                removedPixels, removedLabels, removedHotspots);
        }, (summary, failure) -> {
            resizeAnalysis = false;
            if (!stillCurrent(context) || minecraft.gui.screen() != this) return;
            if (failure != null) {
                error = failure instanceof java.util.concurrent.RejectedExecutionException
                    ? Component.translatable("screen.veiled.cartography.worker_busy").getString()
                    : failure instanceof VeiledOperationException operation ? operation.messages().getFirst().getString()
                    : failure instanceof IllegalArgumentException ? failure.getMessage() : Component.translatable("screen.veiled.cartography.resize_analysis_failed").getString();
                return;
            }
            showPageWindowConfirmation(action, summary, context, form);
        });
    }

    private void showPageWindowConfirmation(
            MapEditorAction.EditPageWindow action,
            Component summary,
            EditorWorkContext context,
            CartographyInspectorFields.Binding form
    ) {
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed && stillCurrent(context)) {
                var oldPage = ClientMapEditorState.cartography().page(action.pageId());
                var old = oldPage.projection(); var window = action.window();
                var expected = new MapProjection(old.originX(), old.originZ(), old.offsetX() - window.left(), old.offsetY() - window.top(),
                    old.scaleX(), old.scaleY(), old.shearX(), old.shearY());
                if (form.apply(action, () -> {})) pendingPageWindow = new PendingPageWindow(context.sessionId(),
                    context.draftRevision(), action.pageId(), window, window.width(), window.height(), expected);
            }
            else if (confirmed) error = Component.translatable("screen.veiled.cartography.page_area_conflict").getString();
            minecraft.gui.setScreen(this);
            if (!confirmed) rebuildWidgets();
        }, Component.translatable("screen.veiled.cartography.edit_page_area"), summary) {
            @Override public boolean isPauseScreen() { return false; }
        });
    }

    private void confirmResize(MapEditorAction.SetPageDimensions.Mode mode, CartographyInspectorFields.Binding form) {
        if (resizeAnalysis) return;
        var page = source();
        var action = new MapEditorAction.SetPageDimensions(page.id(),
            form.number("screen.veiled.cartography.page_width"),
            form.number("screen.veiled.cartography.page_height"), mode);
        var book = ClientMapEditorState.cartography();
        EditorWorkContext context = captureContext(page.id());
        resizeAnalysis = true;
        jobs.submit(TASK_RESIZE, () -> {
            var resized = CartographyEdits.resize(book, action).page(page.id());
            return Component.translatable("screen.veiled.cartography.resize_summary", page.width(), page.height(), resized.width(), resized.height(),
                paintedCells(page.drawing().pixels()), paintedCells(resized.drawing().pixels()), page.drawing().elements().size(), resized.drawing().elements().size(), page.hotspots().size(), resized.hotspots().size());
        }, (summary, failure) -> {
            resizeAnalysis = false;
            if (!stillCurrent(context) || minecraft.gui.screen() != this) return;
            if (failure != null) {
                error = failure instanceof java.util.concurrent.RejectedExecutionException
                    ? Component.translatable("screen.veiled.cartography.worker_busy").getString()
                    : failure instanceof IllegalArgumentException cause && cause.getMessage() != null
                    ? cause.getMessage() : Component.translatable("screen.veiled.cartography.resize_analysis_failed").getString();
                return;
            }
            minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
                if (confirmed && stillCurrent(context)) form.apply(action, () -> {});
                else if (confirmed) error = Component.translatable("screen.veiled.cartography.page_area_conflict").getString();
                minecraft.gui.setScreen(this);
            }, Component.translatable(mode == MapEditorAction.SetPageDimensions.Mode.CROP ? "screen.veiled.cartography.crop" : "screen.veiled.cartography.resample"), summary) {
                @Override public boolean isPauseScreen() { return false; }
            });
        });
    }
    private static long paintedCells(PixelLayer pixels) {
        return pixels.tiles().stream().mapToLong(tile -> Arrays.stream(tile.decode()).filter(color -> color != 0).count()).sum();
    }

    private void actionLiteral(String text, Runnable action) {
        var bounds = layout.inspector();
        var button = addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(text, bounds.width() - 24)), ignored -> action.run())
            .bounds(bounds.left() + 6, row, bounds.width() - 12, 20).build());
        button.visible = row >= bounds.top() + 18 && row + 20 <= bounds.bottom() - 4; row += 24;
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

    private void previewAtPlayer() {
        if (minecraft.player == null) return;
        var player = minecraft.player;
        previewAt(new CartographyViewSource.WorldPosition(player.getX(), player.getY(), player.getZ(), player.getYRot()));
    }
    private void previewAt(CartographyViewSource.WorldPosition position) {
        var book = ClientMapEditorState.cartography();
        String initialPage = MapPageResolver.resolveOnOpen(book, ClientMapEditorState.cartographyPage(), position.x(), position.y(), position.z());
        selectingPreviewPosition = false;
        minecraft.gui.setScreen(new MapViewerScreen(book, initialPage, position, this));
    }
    private void confirm(String key, MapEditorAction action) {
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) commit(action); minecraft.gui.setScreen(this);
        }, Component.translatable(key), Component.translatable(action instanceof MapEditorAction.CopyMapDrawing ? "screen.veiled.cartography.confirm_replace" : "screen.veiled.cartography.confirm_delete")) {
            @Override public boolean isPauseScreen() { return false; }
        });
    }

    private void cancelGesture() {
        if (resizeAnalysis) {
            jobs.cancel(TASK_RESIZE);
            jobs.cancel(TASK_PAGE_WINDOW);
            resizeAnalysis = false;
        }
        if (fillCancellation != null) {
            fillCancellation.set(true);
            fillCancellation = null;
            jobs.cancel(TASK_FILL);
        }
        tools.cancel(); panning = false;
        regionInspector.cancelGesture();
        ClientMapEditorState.pendingStroke(List.of());
    }
    private void applyBrushDiameter() {
        if (brushDiameterBox == null) return;
        String input = brushDiameterBox.getValue();
        if (integer(input) && Integer.parseInt(input) >= 1 && Integer.parseInt(input) <= 16) {
            paint.setDiameter(Integer.parseInt(input));
            values.put("screen.veiled.cartography.brush_diameter", input);
            error = "";
        } else error = Component.translatable("screen.veiled.cartography.brush_diameter_invalid").getString();
    }
    private void addBrushDiameterControl(int x) {
        var box = new EditBox(font, x, 32, 48, 20, Component.translatable("screen.veiled.cartography.brush_diameter"));
        box.setMaxLength(2);
        box.setValue(Integer.toString(paint.diameter()));
        box.setResponder(value -> {
            values.put("screen.veiled.cartography.brush_diameter", value);
            box.setTextColor(integer(value) && Integer.parseInt(value) >= 1 && Integer.parseInt(value) <= 16 ? 0xFFE0E0E0 : 0xFFFF8888);
        });
        box.setTooltip(Tooltip.create(Component.translatable("screen.veiled.cartography.brush_diameter")));
        brushDiameterBox = addRenderableWidget(box);
    }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (getFocused() == brushDiameterBox && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
            applyBrushDiameter();
            return true;
        }
        if (event.isEscape() && selectingPreviewPosition) {
            selectingPreviewPosition = false; showInspector = true; setInspector(Inspector.SETTINGS); return true;
        }
        if (getFocused() instanceof EditBox) return super.keyPressed(event);
        if (event.key() == InputConstants.KEY_X) {
            paint.swap(); rebuildWidgets(); return true;
        }
        if (event.hasControlDown()) {
            if (event.key() == InputConstants.KEY_Z) {
                if (ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()) {
                    if (event.hasShiftDown() && ClientMapEditorState.view().cartography().canRedo()) commit(new MapEditorAction.RedoCartography());
                    else if (!event.hasShiftDown() && ClientMapEditorState.view().cartography().canUndo()) commit(new MapEditorAction.UndoCartography());
                }
                return true;
            }
            if (event.key() == InputConstants.KEY_Y) {
                if (ClientMapEditorState.cartographyReady() && ClientMapEditorState.view().cartography().canRedo()
                        && !CartographyEditClient.pending()) commit(new MapEditorAction.RedoCartography());
                return true;
            }
        }
        if (event.isEscape() && (projectionInspector.calibrating() || eyedropper || !tools.pixels().isEmpty() || !tools.polygon.isEmpty())) {
            cancelGesture(); projectionInspector.cancelCapture(); eyedropper = false; rebuildWidgets(); return true;
        }
        if (event.key() == InputConstants.KEY_DELETE && tools.selection.id != null) { deleteSelection(); return true; }
        if (event.key() == InputConstants.KEY_I) { eyedropper = true; return true; }
        Tool next = switch (event.key()) {
            case InputConstants.KEY_B, InputConstants.KEY_P -> Tool.DRAW; case InputConstants.KEY_E -> Tool.ERASER;
            case InputConstants.KEY_L -> Tool.LINE; case InputConstants.KEY_F -> Tool.FILL;
            case InputConstants.KEY_T -> Tool.TEXT; case InputConstants.KEY_S -> Tool.SELECT;
            default -> null;
        };
        if (next != null) { cancelGesture(); tools.selectTool(next); setInspector(Inspector.DRAWING); return true; }
        return super.keyPressed(event);
    }
    @Override public void tick() {
        super.tick(); var view = ClientMapEditorState.view(); if (view == null) return;
        if (jobsSession != null && !jobsSession.equals(view.sessionId())) {
            cancelGesture();
            jobs.cancelAll();
            sizeCalculationPending = false;
            sizeCalculationRevision = -1;
            sizeCalculationPendingRevision = -1;
        }
        jobsSession = view.sessionId();
        if (pendingPageWindow != null && !view.sessionId().equals(pendingPageWindow.session())) pendingPageWindow = null;
        if (pendingPageWindow != null && view.draftRevision() > pendingPageWindow.revision() && !CartographyEditClient.pending()) {
            var page = ClientMapEditorState.cartography().page(pendingPageWindow.pageId());
            var currentPage = source();
            if (page != null && page.width() == pendingPageWindow.width() && page.height() == pendingPageWindow.height()
                    && page.projection().equals(pendingPageWindow.projection()) && currentPage != null && page.id().equals(currentPage.id()) && transform != null) {
                transform = transform.pan(pendingPageWindow.window().left() * transform.scale(), pendingPageWindow.window().top() * transform.scale());
            }
            pendingPageWindow = null;
        }
        if (ClientMapEditorState.cartographyReady()
                && sizeCalculationRevision != view.cartography().revision()
                && sizeCalculationPendingRevision != view.cartography().revision()) {
            if (sizeCalculationPending) jobs.cancel(TASK_DOCUMENT_SIZE);
            long revision = view.cartography().revision();
            var snapshot = ClientMapEditorState.cartography();
            UUID session = view.sessionId();
            sizeCalculationPending = true;
            sizeCalculationPendingRevision = revision;
            jobs.submit(TASK_DOCUMENT_SIZE, () -> sizeBudget.encodedSize(snapshot), (bytes, failure) -> {
                    if (sizeCalculationPendingRevision == revision) {
                        sizeCalculationPending = false;
                        sizeCalculationPendingRevision = -1;
                    }
                    var current = ClientMapEditorState.view();
                    if (current != null && current.sessionId().equals(session) && current.cartography().revision() == revision) {
                        sizeCalculationRevision = revision;
                        sizeBytes = failure == null ? bytes : -1;
                        sizeCalculationFailed = failure != null;
                        if (failure instanceof java.util.concurrent.RejectedExecutionException)
                            error = Component.translatable("screen.veiled.cartography.worker_busy").getString();
                        if (failure != null) rebuildPages = true;
                    }
                });
        }
        var brush = net.methanium.veiled.client.ClientWorldBrushState.get();
        if (brush != seenBrush) {
            if ((brush == null) != (seenBrush == null)) rebuildPages = true;
            seenBrush = brush;
        }
        if (brush == null) acceptingWorldBrush = false;
        boolean editable = !view.saving() && !CartographyEditClient.pending() && (!configured || ClientMapEditorState.cartographyReady());
        if (formSubmissions.tick(forms)) {
            if (formSubmissions.takeRejected()) error = Component.translatable("screen.veiled.cartography.apply_rejected").getString();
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
        boolean canSave = editable && !forms.anyDirty() && !forms.anyConflicted() && !hasActiveGesture()
            && !ClientMapEditorState.hasPendingMapEditorFields() && !ClientMapEditorState.hasMapEditorFieldConflicts();
        if (undo != null) {
            undo.active = view.cartography().canUndo() && editable;
            redo.active = view.cartography().canRedo() && editable;
            save.active = canSave; saveDraft.active = canSave;
            undo.setTooltip(Tooltip.create(Component.translatable("screen.veiled.map_editor.undo")));
            Component saveTooltip = forms.anyConflicted() ? Component.translatable("screen.veiled.cartography.form_conflict")
                : ClientMapEditorState.hasMapEditorFieldConflicts() ? Component.translatable("screen.veiled.cartography.map_editor_conflict")
                : ClientMapEditorState.hasPendingMapEditorFields() ? Component.translatable("screen.veiled.cartography.map_editor_pending")
                : forms.anyDirty() ? Component.translatable("screen.veiled.cartography.apply_before_save")
                : hasActiveGesture() ? Component.translatable("screen.veiled.cartography.finish_gesture_before_save")
                : Component.translatable("screen.veiled.cartography.publish_status", view.issues().stream().filter(issue -> issue.category().equals("cartography")).count());
            save.setTooltip(Tooltip.create(saveTooltip));
            saveDraft.setTooltip(Tooltip.create(saveTooltip));
        }
        if (ClientMapEditorState.cartographyReady()) documentRevision = view.draftRevision();
        if (ClientMapEditorState.cartographyReady() && source() == null) {
            ClientMapEditorState.cartographyPage(ClientMapEditorState.cartography().basePageId());
            inspector = Inspector.PAGE; values.clear(); inspectedObject = null; formConflict = false; rebuildPages = true;
        }
        if (!formConflict && Objects.equals(inspectedObject, inspectorObject())) selectionRevision = documentRevision;
        if (pendingIssue != null && ClientMapEditorState.cartographyReady()) focusPendingIssue();
        if (seenStatus != ClientMapEditorState.cartographyStatus()) { seenStatus = ClientMapEditorState.cartographyStatus(); rebuildPages = true; }
        if (newPageId != null && ClientMapEditorState.cartographyReady() && ClientMapEditorState.cartography().page(newPageId) != null) {
            ClientMapEditorState.cartographyPage(newPageId); newPageId = null;
        }
        if (seenRevision != view.cartography().revision() && (!view.cartography().configured() || ClientMapEditorState.cartographyReady())) {
            cancelGesture(); seenRevision = view.cartography().revision();
            var current = inspectorObject();
            var key = formKey(inspector, source() == null ? inspectedPageId : source().id());
            forms.observeServer(key, current, view.cartography().revision(), inspectedTargetMissing());
            formConflict = forms.conflicted(key);
            if (!formConflict && !Objects.equals(inspectedObject, current)) {
                inspectedObject = current;
                selectionRevision = documentRevision;
            }
            jobs.cancel(TASK_RESIZE);
            jobs.cancel(TASK_PAGE_WINDOW);
            resizeAnalysis = false;
            rebuildPages = true;
        }
        if (configured != view.cartography().configured()) {
            documentRevision = view.draftRevision(); inspector = Inspector.DRAWING; elementInspector.clearLink(); values.clear(); rebuildPages = true;
        }
        if (page() != null && !page().id().equals(transformedPage)) {
            cancelGesture();
            jobs.cancel(TASK_RESIZE);
            jobs.cancel(TASK_PAGE_WINDOW);
            resizeAnalysis = false;
            syncTransform(); rebuildPages = true;
        }
        if (brush != null && !acceptingWorldBrush && ClientMapEditorState.cartographyReady()
                && !view.saving() && !CartographyEditClient.pending()) {
            acceptingWorldBrush = submit(new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.FINISH));
        }
        if (rebuildPages) {
            // Keep keyboard focus while rebuilding a filtered list.
            boolean searchFocused = getFocused() instanceof EditBox box && !fields.contains(box);
            rebuildPages = false; rebuildWidgets();
            if (searchFocused) for (var child : children()) if (child instanceof EditBox box && !fields.contains(box)) { setFocused(box); break; }
        }
    }
    private boolean hasActiveGesture() {
        return resizeAnalysis || fillCancellation != null || !tools.pixels().isEmpty() || !tools.polygon.isEmpty() || projectionInspector.calibrating()
            || regionInspector.dragging() || eyedropper || elementInspector.choosingArrival()
            || elementInspector.choosingDestination() || chooseCopy || chooseRedirect
            || selectingPreviewPosition;
    }
    private MapPoint point(double x, double y) {
        var point = transform.toCanvas(x, y); var page = page();
        return new MapPoint(Math.clamp(Math.floor(point.x()), 0, page.width() - 1), Math.clamp(Math.floor(point.y()), 0, page.height() - 1));
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (brushDiameterBox != null && getFocused() == brushDiameterBox && (event.x() < brushDiameterBox.getX() || event.x() >= brushDiameterBox.getX() + brushDiameterBox.getWidth()
                || event.y() < brushDiameterBox.getY() || event.y() >= brushDiameterBox.getY() + brushDiameterBox.getHeight())) applyBrushDiameter();
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && showPages && pages.beginDrag(event.x(), event.y())) return true;
        if (page() == null || transform == null || !layout.canvas().contains(event.x(), event.y()))
            return super.mouseClicked(event, doubleClick);
        setFocused(null);
        if (event.button() == InputConstants.MOUSE_BUTTON_MIDDLE || tools.tool == Tool.PAN && inspector != Inspector.REGIONS && !projectionInspector.calibrating()
                && !elementInspector.choosingArrival()) { panning = true; return true; }
        if (!ClientMapEditorState.cartographyReady() || CartographyEditClient.pending() || fillCancellation != null) return true;
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT
                && pageInspector.beginBounds(page(), transform, event.x(), event.y())) {
            return true;
        }
        if (inspector == Inspector.REGIONS
                && regionInspector.mouseClicked(source(), transform, event)) return true;
        boolean painting = tools.tool == Tool.DRAW || tools.tool == Tool.ERASER || tools.tool == Tool.LINE
            || tools.tool == Tool.RECTANGLE || tools.tool == Tool.OUTLINE || tools.tool == Tool.FILL;
        boolean leftClick = event.button() == InputConstants.MOUSE_BUTTON_LEFT;
        boolean rightClick = event.button() == InputConstants.MOUSE_BUTTON_RIGHT;
        boolean allowedButton = leftClick || (rightClick && (painting || eyedropper));
        if (!allowedButton) return super.mouseClicked(event, doubleClick);
        var raw = transform.toCanvas(event.x(), event.y());
        if (raw.x() < 0 || raw.y() < 0 || raw.x() >= page().width() || raw.y() >= page().height()) return true;
        MapPoint point = point(event.x(), event.y());
        if (selectingPreviewPosition) {
            var world = page().projection().unproject(point);
            previewAt(new CartographyViewSource.WorldPosition(world.x(), minecraft.player == null ? 0 : minecraft.player.getY(),
                world.z(), minecraft.player == null ? 0 : minecraft.player.getYRot()));
            return true;
        }
        if (elementInspector.choosingArrival()) { elementInspector.arrivalPoint(point); rebuildWidgets(); return true; }
        if (settingsInspector.showReferences()) {
            var reference = CartographyReferenceMarker.from(ClientMapEditorState.view()).stream()
                .filter(marker -> {
                    var projected = page().projection().project(marker.position().x(), marker.position().y());
                    var screen = transform.toScreen(projected);
                    return Math.hypot(screen.x() - event.x(), screen.y() - event.y()) <= 9;
                }).findFirst().orElse(null);
            if (reference != null) {
                ClientMapEditorState.select(reference.target());
                minecraft.gui.setScreen(new MapEditorScreen());
                return true;
            }
        }
        if (inspector == Inspector.PROJECTION && projectionInspector.calibrating()) {
            checked(() -> projectionInspector.calibrateAt(point));
            return true;
        }
        if (eyedropper) {
            paint.selectButton(event.button());
            int sampled = page().drawing().pixels().sample((int) point.x(), (int) point.y());
            if (sampled != 0) paint.setColor(paint.active(), sampled);
            eyedropper = false; rebuildWidgets(); return true;
        }
        boolean labelTool = tools.tool == Tool.TEXT, linkTool = tools.tool == Tool.HOTSPOT || tools.tool == Tool.POLYGON;
        if (labelTool && (settingsInspector.lockLabels() || !settingsInspector.showLabels())
                || linkTool && (settingsInspector.lockLinks() || !settingsInspector.showLinks())
                || tools.tool != Tool.SELECT && !labelTool && !linkTool
                    && (settingsInspector.lockPaint() || !settingsInspector.showPaint())) return true;
        if (tools.tool == Tool.TEXT) {
            tools.selection.id = null; elementInspector.labelPosition(point); setInspector(Inspector.LABEL); return true;
        }
        if (tools.tool == Tool.FILL) { paint.selectButton(event.button()); fillAt(point); return true; }
        var selectable = overlayPage(page(), true, !settingsInspector.lockLabels() && settingsInspector.showLabels(),
            !settingsInspector.lockLinks() && settingsInspector.showLinks());
        checked(() -> tools.begin(selectable, point, new MapPoint(event.x(), event.y()), transform.scale(), doubleClick, event.button()));
        if (tools.tool == Tool.SELECT) {
            var hotspot = tools.selection.hotspot(page());
            if (hotspot != null) elementInspector.openLink(page(), hotspot);
            else if (tools.selection.element(page()) != null) setInspector(Inspector.LABEL);
            else setInspector(Inspector.DRAWING);
        } else if (tools.tool == Tool.POLYGON) rebuildWidgets();
        return true;
    }
    private void fillAt(MapPoint point) {
        var snapshot = page();
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        fillCancellation = cancelled;
        EditorWorkContext context = captureContext(snapshot.id());
        boolean terrain = tools.tool != Tool.ERASER && paint.source() == CartographyPaintSource.SURFACE;
        int color = tools.tool == Tool.ERASER ? 0 : paint.color();
        jobs.submit(TASK_FILL, () -> terrain
            ? PixelPainting.fillSelection(snapshot.drawing().pixels(), snapshot.width(), snapshot.height(), (int) point.x(), (int) point.y(), 32_000_000,
                () -> cancelled.get() || Thread.currentThread().isInterrupted())
            : PixelPainting.fill(snapshot.drawing().pixels(), snapshot.width(), snapshot.height(), (int) point.x(), (int) point.y(), color, 32_000_000,
                () -> cancelled.get() || Thread.currentThread().isInterrupted()), (spans, failure) -> {
                if (fillCancellation != cancelled) return;
                fillCancellation = null;
                if (cancelled.get() || !stillCurrent(context)) return;
                if (failure != null) { error = Component.translatable("screen.veiled.cartography.fill_too_large").getString(); return; }
                if (!spans.isEmpty()) {
                    try {
                        if (terrain) commit(new MapEditorAction.PaintMapTerrain(snapshot.id(), spans));
                        else commit(new MapEditorAction.PaintMapPixels(snapshot.id(), spans));
                    } catch (IllegalArgumentException invalid) {
                        error = Component.translatable("screen.veiled.cartography.fill_too_large").getString();
                    }
                }
            });
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (panning && transform != null) { transform = transform.pan(dx, dy); return true; }
        if (pageInspector.draggingBounds()) {
            pageInspector.dragBounds(transform, event.x(), event.y());
            return true;
        }
        if (regionInspector.dragging())
            return regionInspector.mouseDragged(source(), transform, event);
        if (ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending() && transform != null && page() != null
                && !elementInspector.choosingArrival()) {
            try { if (tools.drag(page(), point(event.x(), event.y()), transform.scale())) return true; }
            catch (IllegalArgumentException failure) { cancelGesture(); error = failure.getMessage(); }
        }
        return super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (showPages && pages.endDrag(event.x(), event.y())) return true;
        if (panning) { panning = false; return true; }
        if (regionInspector.dragging()) return regionInspector.mouseReleased(source(), transform, event);
        if (pageInspector.draggingBounds()) {
            var proposed = pageInspector.finishBounds();
            if (proposed != null) {
                pageInspector.updateWindowDraft(proposed);
                try { confirmPageWindow(proposed, pageInspector.discardOutside()); }
                catch (RuntimeException failure) { error = failure.getMessage(); rebuildWidgets(); }
            }
            return true;
        }
        if (tools.releasesGesture(event.button()) && ClientMapEditorState.cartographyReady() && transform != null && page() != null
                && !elementInspector.choosingArrival()) {
            // Include the final cursor cell even when no intermediate drag event arrived.
            try { if (layout.canvas().contains(event.x(), event.y())) tools.drag(page(), point(event.x(), event.y()), transform.scale()); }
            catch (IllegalArgumentException failure) { cancelGesture(); error = failure.getMessage(); return true; }
            MapEditorAction action;
            try { action = tools.release(page(), new MapPoint(event.x(), event.y()), transform.scale()); }
            catch (IllegalArgumentException failure) { cancelGesture(); error = failure.getMessage(); return true; }
            if (action != null) { commit(action); return true; }
            if (tools.tool == Tool.HOTSPOT && !tools.polygon.isEmpty()) { finishPolygon(); return true; }
        }
        return super.mouseReleased(event);
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (layout.pages() != null && layout.pages().contains(x, y)) { pages.offset = Math.max(0, pages.offset - (int) vertical); rebuildWidgets(); return true; }
        if (layout.inspector() != null && layout.inspector().contains(x, y)) {
            inspectorScroll = Math.clamp(inspectorScroll - (int) (vertical * 24), 0, Math.max(0, inspectorContentHeight - layout.inspector().height() + 12)); rebuildWidgets(); return true;
        }
        if (transform != null && layout.canvas().contains(x, y)) { transform = transform.zoom(x, y, Math.pow(1.15, vertical)); return true; }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }
    private void deleteSelection() {
        if (source() == null) return;
        if (tools.selection.element(source()) == null && tools.selection.hotspot(source()) == null) return;
        MapEditorAction action = tools.selection.element(source()) != null ? new MapEditorAction.RemoveMapElement(source().id(), tools.selection.id)
            : new MapEditorAction.RemoveMapHotspot(source().id(), tools.selection.id);
        if (commit(action)) { tools.selection.id = null; elementInspector.clearLink(); setInspector(Inspector.DRAWING); }
    }
    private void finishPolygon() {
        if (source() == null || !tools.finishPolygon()) { error = Component.translatable("validation.veiled.cartography.polygon").getString(); return; }
        elementInspector.openLink(source(), new MapHotspot(UUID.randomUUID().toString(), source().displayName(), List.copyOf(tools.polygon), 0,
            new MapHotspotAction.OpenPage(source().id(), MapPolygons.interiorPoint(tools.polygon)))); tools.polygon.clear();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        MapCanvasRenderer.beginFrame();
        // Background and paper precede widgets so side panels never get covered by the canvas.
        if (layout == null) return;
        // A document can finish loading after init but before the next screen tick.
        if (configured) syncTransform();
        graphics.fill(0, 0, width, 80, 0xD0181D19);
        graphics.fill(0, height - 24, width, height, 0xD0181D19);
        for (var bounds : new UiRect[] {layout.pages(), layout.inspector()}) if (bounds != null)
            graphics.fill(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), 0xE01C211D);
        if (configured && page() != null && transform != null) {
            var bounds = layout.canvas();
            paper.extract(graphics, bounds, Objects.hash(editorSession, page().id()), false, false);
            var page = page();
            if (inspector == Inspector.PROJECTION) page = projectionInspector.previewPage(page);
            List<PixelSpan> spans = tools.pixels(); var pending = CartographyEditClient.pixelPreview();
            var brush = net.methanium.veiled.client.ClientWorldBrushState.get();
            if (spans.isEmpty() && brush != null && brush.pageId().equals(page.id())) spans = brush.preview();
            if (spans.isEmpty() && pending != null && pending.pageId().equals(page.id())) spans = pending.spans();
            if (spans.isEmpty() && layout.canvas().contains(mouseX, mouseY)
                    && settingsInspector.showPaint() && !settingsInspector.lockPaint()
                    && (tools.tool == Tool.DRAW || tools.tool == Tool.ERASER || tools.tool == Tool.LINE
                        || tools.tool == Tool.OUTLINE || tools.tool == Tool.RECTANGLE)) {
                var cursor = transform.toCanvas(mouseX, mouseY);
                if (cursor.x() >= 0 && cursor.y() >= 0 && cursor.x() < page.width() && cursor.y() < page.height()) {
                    var footprint = new PixelStroke(page.width(), page.height(), paint.diameter(),
                    tools.tool == Tool.ERASER ? 0 : paint.color());
                    footprint.segment(point(mouseX, mouseY), point(mouseX, mouseY));
                    spans = footprint.spans(CartographyLimits.PIXEL_SPANS);
                }
            }
            List<MapPoint> polygon = tools.movedPolygon.isEmpty() ? tools.polygon : tools.movedPolygon;
            if (inspector == Inspector.LINK && !elementInspector.choosingArrival()
                    && elementInspector.selectedHotspot() != null && tools.movedPolygon.isEmpty()) {
                var selectedLink = elementInspector.selectedHotspot();
                var closed = new ArrayList<>(selectedLink.polygon()); closed.add(selectedLink.polygon().getFirst()); polygon = closed;
            }
            MapElement preview = tools.preview != null ? tools.preview : CartographyEditClient.preview();
            if (preview == null && inspector == Inspector.LABEL && selectionRevision == documentRevision)
                preview = elementInspector.previewLabel();
            page = overlayPage(page, settingsInspector.showPaint(), settingsInspector.showLabels(), settingsInspector.showLinks());
            MapCanvasRenderer.render(graphics, page, transform, new MapRenderOptions(settingsInspector.showLinks(), showGrid,
                elementInspector.choosingArrival() ? null : tools.selection.id,
                settingsInspector.showLabels() ? preview : null, elementInspector.choosingArrival() ? List.of() : polygon, minecraft.player,
                settingsInspector.showPaint() ? spans : List.of(), gridOpacity), bounds);
            if (pageInspector.editingBounds() || pageInspector.draggingBounds()) {
                var proposal = pageInspector.previewBounds() == null
                    ? new MapPageWindow(0, 0, source().width(), source().height())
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
            if (settingsInspector.showReferences() && !elementInspector.choosingArrival()) renderReferenceMarkers(graphics, page, bounds);
            if (elementInspector.choosingArrival() && elementInspector.arrivalPoint() != null) {
                graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
                var position = transform.toScreen(elementInspector.arrivalPoint());
                graphics.fill((int) position.x() - 3, (int) position.y() - 3, (int) position.x() + 4, (int) position.y() + 4, 0xFFE46820);
                graphics.disableScissor();
            }
            if (inspector == Inspector.REGIONS) {
                var issues = ClientMapEditorState.view().issues();
                overlays.renderRegions(graphics, font, page, transform, bounds, regionInspector.overlayState(source()),
                    region -> issues.stream().anyMatch(issue -> issue.cartography() != null
                        && issue.cartography().pageId().equals(source().id())
                        && issue.cartography().objectId().equals(region.id())));
            }
            if (inspector == Inspector.PROJECTION) {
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
                    var existing = transform.toScreen(source().projection().project(world.x(), world.z()));
                    var proposed = transform.toScreen(projectionInspector.preview().project(world.x(), world.z()));
                    MapCanvasRenderer.line(graphics, existing, proposed, 0xFFB747D4);
                    graphics.fill((int) existing.x() - 2, (int) existing.y() - 2, (int) existing.x() + 3, (int) existing.y() + 3, 0xFFB747D4);
                }
                graphics.disableScissor();
            }
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (layout.pages() != null) pages.extract(graphics, font);
        var view = ClientMapEditorState.view();
        if (view != null && width >= 560) graphics.text(font, font.plainSubstrByWidth(view.displayName(), width - 390), 202, 12, 0xFFDCCDA7, false);
        if (!configured) { graphics.centeredText(font, Component.translatable("screen.veiled.map.no_map"), width / 2, height / 2 - 20, 0xFFFFFFFF); return; }
        if (layout.pages() != null) graphics.text(font, Component.translatable(elementInspector.choosingDestination() ? "screen.veiled.cartography.link_target"
            : chooseCopy ? "screen.veiled.cartography.copy_drawing" : chooseRedirect ? "screen.veiled.cartography.redirect_choose_page" : "screen.veiled.map.pages"),
            layout.pages().left() + 4, layout.pages().top() + 3, 0xFFDCCDA7, false);
        if (layout.inspector() != null) {
            var bounds = layout.inspector(); graphics.enableScissor(bounds.left(), bounds.top() + 18, bounds.right(), bounds.bottom());
            for (var caption : captions) {
                int available = bounds.width() - 12;
                graphics.text(font, font.plainSubstrByWidth(caption.text(), available), caption.x(), caption.y(), caption.color(), false);
                if (font.width(caption.text()) > available && mouseX >= caption.x() && mouseX < bounds.right() - 6
                        && mouseY >= caption.y() && mouseY < caption.y() + font.lineHeight)
                    graphics.setTooltipForNextFrame(font, Component.literal(caption.text()), mouseX, mouseY);
            }
            for (var validation : validations) if (!validation.valid().test(validation.box().getValue()))
                graphics.text(font, font.plainSubstrByWidth(Component.translatable(validation.message()).getString(), bounds.width() - 12), bounds.left() + 6, validation.y(), 0xFFFF8888, false);
            graphics.disableScissor();
            graphics.text(font, Component.translatable("screen.veiled.cartography.properties"), bounds.left() + 6, bounds.top() + 3, 0xFFFFFFFF, false);
        }
        String status = error;
        if (selectingPreviewPosition && status.isEmpty()) status = Component.translatable("screen.veiled.cartography.preview_position_prompt").getString();
        if (status.isEmpty() && formConflict) status = Component.translatable("screen.veiled.cartography.form_conflict").getString();
        if (status.isEmpty() && !ClientMapEditorState.cartographyReady()) status = Component.translatable(ClientMapEditorState.cartographyStatus() == ClientMapEditorState.CartographyStatus.FAILED ? "screen.veiled.cartography.load_failed" : "screen.veiled.map.loading").getString();
        if (status.isEmpty() && (inspector == Inspector.LINK || inspector == Inspector.LABEL) && selectionRevision != documentRevision) status = Component.translatable("error.veiled.map.editor_action_stale").getString();
        if (status.isEmpty() && page() != null) status = font.plainSubstrByWidth(page().displayName(), width / 4) + " | " + Component.translatable("screen.veiled.cartography." + tools.tool.name().toLowerCase(Locale.ROOT)).getString() + " | " + Math.round(transform.scale() * 100) + "%";
        if (error.isEmpty() && inspector == Inspector.PROJECTION && page() != null && minecraft.player != null) {
            var player = minecraft.player; var projected = page().projection().project(player.getX(), player.getZ());
            status = "%s | X/Z %.1f, %.1f | pixel %.1f, %.1f | %s".formatted(page().displayName(), player.getX(), player.getZ(), projected.x(), projected.y(),
                Component.translatable(CartographyValidator.inside(page(), projected) ? "screen.veiled.cartography.position_inside" : "screen.veiled.cartography.position_outside").getString());
        }
        if (page() != null && transform != null && layout.canvas().contains(mouseX, mouseY)) {
            var cell = transform.toCanvas(mouseX, mouseY); var world = page().projection().unproject(cell);
            status += " | cell %d,%d | X/Z %.1f,%.1f".formatted((int) Math.floor(cell.x()), (int) Math.floor(cell.y()), world.x(), world.z());
        }
        String syncStatus = "";
        if (view != null) {
            String sync = Component.translatable(view.saving() ? "screen.veiled.cartography.saving" : CartographyEditClient.pending() ? "screen.veiled.cartography.pending" : "screen.veiled.cartography.accepted", documentRevision).getString();
            syncStatus = sync + " | " + Component.translatable(view.dirty() ? "screen.veiled.cartography.unsaved" : "screen.veiled.cartography.saved").getString();
            if (view.cartography().unpublished()) syncStatus += " | " + Component.translatable("screen.veiled.cartography.unpublished").getString();
            if (forms.anyDirty()) syncStatus += " | " + Component.translatable("screen.veiled.cartography.local_input").getString();
            if (!view.editorNames().isEmpty()) syncStatus += " | " + Component.translatable("screen.veiled.cartography.editors_present",
                String.join(", ", view.editorNames())).getString();
            if (sizeBytes >= 0) syncStatus += " | " + Component.translatable("screen.veiled.cartography.size_budget",
                sizeBytes / 1024, CartographyLimits.DOCUMENT_BYTES / 1024).getString();
        }
        graphics.text(font, font.plainSubstrByWidth(status, width - 12), 6, height - 23, 0xFFDCCDA7, false);
        graphics.text(font, font.plainSubstrByWidth(syncStatus, width - 12), 6, height - 11, 0xFFDCCDA7, false);
    }
    private void renderReferenceMarkers(GuiGraphicsExtractor graphics, MapPage page, UiRect bounds) {
        overlays.renderReferenceMarkers(graphics, font, page, transform, bounds,
            CartographyReferenceMarker.from(ClientMapEditorState.view()));
    }
     private final class GridOpacitySlider extends AbstractSliderButton {
        private GridOpacitySlider(int x, int y, int width, int height) {
            super(x, y, width, height, Component.empty(), gridOpacity / 255.0);
            updateMessage();
        }
        @Override protected void updateMessage() {
            setMessage(Component.translatable("screen.veiled.cartography.grid_opacity", Math.round(value * 100)));
        }
        @Override protected void applyValue() { gridOpacity = (int) Math.round(value * 255); }
    }
    public void dispose() {
        if (disposed) return;
        disposed = true;
        cancelGesture();
        jobs.close();
    }
    @Override public void onClose() {
        cancelGesture();
        jobs.cancelAll();
        resizeAnalysis = false;
        sizeCalculationPending = false;
        sizeCalculationPendingRevision = -1;
        super.onClose();
    }
}
