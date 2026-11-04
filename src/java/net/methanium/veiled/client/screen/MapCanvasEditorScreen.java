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
    private final MapCanvasToolController tools = new MapCanvasToolController();
    private final LetterPaperRenderer paper = new LetterPaperRenderer();
    private final CartographyPageList pages = new CartographyPageList();
    private CartographyWorkspaceLayout layout;
    private MapCanvasTransform transform;
    private final Map<String, MapCanvasTransform> transforms = new HashMap<>();
    private String transformedPage;
    private Inspector inspector = Inspector.DRAWING;
    private boolean showPages, showInspector = true, panning, chooseTarget, chooseCopy, chooseRedirect, arrival, reciprocal = true;
    private boolean configured, rebuildPages;
    private ClientMapEditorState.CartographyStatus seenStatus;
    private long seenRevision = -1, selectionRevision = -1;
    private String sourceId, targetId, regionId;
    private String newPageId;
    private MapHotspot link;
    private MapPoint focus, labelPosition;
    private boolean replacingLink;
    private final Map<String, String> values = new HashMap<>();
    private final Map<String, Map<String, String>> formDrafts = new HashMap<>();
    private final Map<String, Object> formBaselines = new HashMap<>();
    private final Map<String, Map<String, String>> formInitials = new HashMap<>();
    private final Set<String> dirtyForms = new HashSet<>();
    private Object inspectedObject;
    private String inspectedPageId;
    private boolean formConflict;
    private boolean formDirty, showPalette, showGroupControls;
    private int gridOpacity = 48;
    private boolean showGrid = true;
    private final MapRegionHandles regionHandles = new MapRegionHandles();
    private MapPoint regionStart;
    private boolean showPaint = true, showLabels = true, showLinks = true, lockPaint, lockLabels, lockLinks;
    private boolean showReferenceMarkers;
    private boolean selectingPreviewPosition;
    private WorldXZ pendingWorldFocus;
    private MapPoint regionResolutionPosition;
    private String regionResolutionPage;
    private String regionPreviewResolutionPage;
    private final Set<String> hiddenLabelCategories = new HashSet<>();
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
    private boolean calibrating, advancedCalibration, eyedropper;
    private boolean brushOutline, brushRestrictY;
    private net.methanium.veiled.network.payload.cartography.WorldBrushStatePayload seenBrush;
    private boolean acceptingWorldBrush;
    private double worldX, worldZ;
    private final List<WorldXZ> calibrationWorld = new ArrayList<>();
    private final List<MapPoint> calibrationMap = new ArrayList<>();
    private final List<WorldXZ> verificationWorld = new ArrayList<>();
    private final List<MapPoint> verificationMap = new ArrayList<>();
    private MapProjection calibrationPreview;
    private java.util.concurrent.atomic.AtomicBoolean fillCancellation;
    private boolean resizeAnalysis;
    private final CartographySizeBudget sizeBudget = new CartographySizeBudget();
    private long sizeCalculationRevision = -1;
    private long sizeBytes = -1;
    private boolean sizeCalculationPending;
    private record OverlayKey(String pageId, long revision, MapProjection projection, boolean paint, boolean labels,
            boolean links, Set<String> hiddenCategories) {}
    private OverlayKey overlayKey;
    private MapPage overlayPage;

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
        values.clear(); tools.selection.id = target.objectId(); regionId = target.objectId();
        switch (target.section()) {
            case "hotspots" -> {
                var hotspot = tools.selection.hotspot(source());
                if (hotspot != null) openLink(hotspot); else setInspector(Inspector.PAGE);
            }
            case "drawing.elements" -> setInspector(tools.selection.element(source()) == null ? Inspector.PAGE : Inspector.LABEL);
            case "worldRegions" -> setInspector(Inspector.REGIONS);
            case "projection" -> setInspector(Inspector.PROJECTION);
            case "settings" -> setInspector(Inspector.SETTINGS);
            default -> setInspector(Inspector.PAGE);
        }
        syncTransform();
        var element = tools.selection.element(source()); var hotspot = tools.selection.hotspot(source());
        var region = source().worldRegions().stream().filter(candidate -> candidate.id().equals(regionId)).findFirst().orElse(null);
        MapPoint center = hotspot != null ? MapPolygons.interiorPoint(hotspot.polygon()) : element instanceof MapElement.Label label ? label.position()
            : region != null ? source().projection().project((region.minX() + (double) region.maxX()) / 2, (region.minZ() + (double) region.maxZ()) / 2) : null;
        if (center != null && layout != null) transform = transform.center(center, (layout.canvas().left() + layout.canvas().right()) / 2.0, (layout.canvas().top() + layout.canvas().bottom()) / 2.0);
    }

    private Object inspectorObject() {
        var page = source(); if (page == null) return null;
        return switch (inspector) {
            case PAGE -> List.of(page.displayName(), page.width(), page.height());
            case PROJECTION -> page.projection();
            case REGIONS -> page.worldRegions().stream().filter(region -> region.id().equals(regionId)).findFirst();
            case LABEL -> List.of(Optional.ofNullable(tools.selection.element(page)), page.width(), page.height());
            case LINK -> {
                var target = ClientMapEditorState.cartography().page(targetId);
                yield List.of(page.hotspots().stream().filter(hotspot -> link != null && hotspot.id().equals(link.id())).findFirst(),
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
        cancelGesture(); inspector = Inspector.REGIONS; inspectorScroll = 0;
        arrival = chooseTarget = chooseCopy = false; link = null; values.clear();
        showPages = false; showInspector = true;
    }
    private MapPage source() {
        var book = ClientMapEditorState.cartography(); return book == null ? null : book.page(ClientMapEditorState.cartographyPage());
    }
    private MapPage page() {
        var book = ClientMapEditorState.cartography();
        return book == null ? null : arrival ? book.page(targetId) : source();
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
        formDirty = false;
        var view = ClientMapEditorState.view(); if (view == null) return;
        configured = view.cartography().configured();
        int controlWidth = Math.max(20, Math.min(44, (width - 194) / 4));
        button("gui.veiled.back", 6, 6, controlWidth, this::onClose);
        undo = button("screen.veiled.map_editor.undo", 10 + controlWidth, 6, controlWidth, () -> commit(new MapEditorAction.UndoCartography()));
        redo = button("screen.veiled.map_editor.redo", 14 + controlWidth * 2, 6, controlWidth, () -> commit(new MapEditorAction.RedoCartography()));
        button("screen.veiled.map.fit", 18 + controlWidth * 3, 6, controlWidth, () -> { if (page() != null) transform = fit(); });
        saveDraft = button("screen.veiled.cartography.save_draft", width - 174, 6, 88, () -> save(new MapEditorAction.SaveDraft()));
        save = button("screen.veiled.cartography.publish", width - 82, 6, 76, () -> save(new MapEditorAction.Save()));
        undo.setTooltip(Tooltip.create(Component.translatable("screen.veiled.map_editor.undo")));
        if (ClientMapEditorState.cartographyStatus() == ClientMapEditorState.CartographyStatus.FAILED)
            button("screen.veiled.cartography.retry", width - 100, height - 24, 94, ClientMapEditorState::retryCartography);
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
        pages.reorder = chooseTarget || chooseCopy || chooseRedirect ? null : (id, index) -> commit(new MapEditorAction.MoveMapPage(id, index));
        if (layout.pages() != null) pages.build(layout.pages(), font, book, chooseTarget ? targetId : chooseRedirect ? deletingPageId : source().id(),
            widget -> addRenderableWidget(widget), this::choosePage, () -> rebuildPages = true, this::newPage);
        if (layout.inspector() != null) buildInspector();
        if (inspectedObject == null) { inspectedObject = inspectorObject(); inspectedPageId = source().id(); }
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
        var key = new OverlayKey(page.id(), revision, page.projection(), paint, labels, links, Set.copyOf(hiddenLabelCategories));
        if (key.equals(overlayKey)) return overlayPage;
        overlayKey = key;
        overlayPage = new MapPage(page.id(), page.displayName(), page.width(), page.height(), page.projection(),
            new MapDrawing(paint ? page.drawing().pixels() : PixelLayer.empty(), labels ? page.drawing().elements().stream()
                .filter(element -> !hiddenLabelCategories.contains(((MapElement.Label) element).style().category())).toList() : List.of()),
            links ? page.hotspots() : List.of(), page.worldRegions());
        return overlayPage;
    }

    private Button button(String key, int x, int y, int w, Runnable action) {
        var button = addRenderableWidget(Button.builder(Component.translatable(key), ignored -> action.run()).bounds(x, y, Math.max(16, w), 20).build());
        button.setTooltip(Tooltip.create(Component.translatable(key)));
        return button;
    }
    private String formKey(Inspector section, String pageId) {
        String objectId = switch (section) {
            case LABEL -> tools.selection.id;
            case LINK -> link == null ? null : link.id();
            case REGIONS -> regionId;
            default -> null;
        };
        return pageId + "/" + section + (objectId == null ? "" : "/" + objectId);
    }
    private void save(MapEditorAction action) {
        if (formConflict) {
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
        if (!dirtyForms.isEmpty() || formDirty) {
            error = Component.translatable("screen.veiled.cartography.apply_before_save").getString();
            return;
        }
        if (resizeAnalysis || fillCancellation != null || !tools.pixels().isEmpty() || !tools.polygon.isEmpty() || calibrating
                || regionStart != null || regionHandles.dragging) {
            error = Component.translatable("screen.veiled.cartography.finish_gesture_before_save").getString();
            return;
        }
        commit(action);
    }
    private void setInspector(Inspector next) {
        var view = ClientMapEditorState.view();
        if (view != null && ClientMapEditorState.cartographyReady()) documentRevision = view.draftRevision();
        if (next != Inspector.LINK) { arrival = chooseTarget = false; link = null; }
        if (next != Inspector.PAGE) chooseCopy = false;
        chooseRedirect = false;
        if (next != Inspector.PROJECTION) calibrating = false;
        String pageId = source() == null ? "" : source().id();
        if (inspectedObject != null && !values.isEmpty()) {
            String key = formKey(inspector, inspectedPageId);
            formDrafts.put(key, new HashMap<>(values));
            formBaselines.put(key, inspectedObject);
        }
        inspector = next; inspectorScroll = 0; values.clear();
        String key = formKey(next, pageId);
        values.putAll(formDrafts.getOrDefault(key, Map.of()));
        error = ""; selectionRevision = documentRevision;
        inspectedObject = formBaselines.getOrDefault(key, inspectorObject());
        inspectedPageId = pageId;
        formConflict = !Objects.equals(inspectedObject, inspectorObject());
        showInspector = true; showPages = false; rebuildWidgets();
    }
    private void choosePage(String id) {
        if (chooseRedirect) {
            chooseRedirect = false; showPages = false; showInspector = true;
            confirmRedirect(deletingPageId, id);
        } else if (chooseTarget) {
            targetId = id; focus = null; arrival = true; chooseTarget = false; showPages = false; showInspector = true;
            inspectedObject = inspectorObject();
        } else if (chooseCopy) {
            chooseCopy = false; showPages = false; showInspector = true;
            if (!id.equals(source().id())) {
                var action = new MapEditorAction.CopyMapDrawing(source().id(), id);
                if (source().drawing().pixels().tiles().isEmpty() && source().drawing().elements().isEmpty()) commit(action);
                else confirm("screen.veiled.cartography.copy_drawing", action);
            }
        } else {
            cancelGesture(); link = null; arrival = false; resetCalibration();
            String previousKey = formKey(inspector, source().id());
            formDrafts.put(previousKey, new HashMap<>(values));
            formBaselines.put(previousKey, inspectedObject);
            values.clear(); ClientMapEditorState.cartographyPage(id); tools.selection.id = null; inspector = Inspector.PAGE;
            String nextKey = formKey(inspector, id);
            values.putAll(formDrafts.getOrDefault(nextKey, Map.of())); showPages = false; showInspector = true;
            inspectedPageId = id; inspectedObject = formBaselines.getOrDefault(nextKey, inspectorObject());
            formConflict = !Objects.equals(inspectedObject, inspectorObject()); selectionRevision = documentRevision;
        }
        rebuildWidgets();
    }
    private void newPage() {
        setInspector(Inspector.PAGE); values.put("new_page", "true"); rebuildWidgets();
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
    private EditBox field(String key, String initial, int limit, Predicate<String> valid) {
        var bounds = layout.inspector();
        var box = fieldAt(key, initial, limit, valid, bounds.left() + 6, bounds.width() - 12, row);
        row += 50;
        return box;
    }
    private void fieldPair(String firstKey, String firstValue, Predicate<String> firstValid,
            String secondKey, String secondValue, Predicate<String> secondValid) {
        var bounds = layout.inspector();
        int gap = 6, available = bounds.width() - 18, half = (available - gap) / 2;
        fieldAt(firstKey, firstValue, 32, firstValid, bounds.left() + 6, half, row);
        fieldAt(secondKey, secondValue, 32, secondValid, bounds.left() + 12 + half + gap, half, row);
        row += 50;
    }
    private EditBox fieldAt(String key, String initial, int limit, Predicate<String> valid, int x, int width, int y) {
        var bounds = layout.inspector();
        captions.add(new Caption(Component.translatable(key).getString(), x, y, 0xFFDCCDA7));
        var box = new EditBox(font, x, y + 16, width, 18, Component.translatable(key));
        box.setMaxLength(limit); box.setValue(values.getOrDefault(key, initial));
        formDirty |= !box.getValue().equals(initial);
        values.putIfAbsent(key, initial);
        String draftKey = formKey(inspector, source().id());
        formInitials.computeIfAbsent(draftKey, ignored -> new HashMap<>()).put(key, initial);
        if (!box.getValue().equals(initial)) dirtyForms.add(draftKey);
        box.setResponder(value -> {
            values.put(key, value);
            var baseline = formInitials.get(draftKey);
            if (baseline.entrySet().stream().anyMatch(entry -> !Objects.equals(values.get(entry.getKey()), entry.getValue()))) dirtyForms.add(draftKey);
            else dirtyForms.remove(draftKey);
            formDirty = !dirtyForms.isEmpty();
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
    private boolean commit(MapEditorAction action) {
        boolean workspaceAction = action instanceof MapEditorAction.CreateMap || action instanceof MapEditorAction.Undo
            || action instanceof MapEditorAction.Redo || action instanceof MapEditorAction.Save || action instanceof MapEditorAction.SaveDraft;
        if (!ClientMapEditorState.cartographyReady() && !workspaceAction) return false;
        if (formConflict && !(action instanceof MapEditorAction.Save) && !(action instanceof MapEditorAction.SaveDraft) && !(action instanceof MapEditorAction.Undo) && !(action instanceof MapEditorAction.Redo)) {
            error = Component.translatable("screen.veiled.cartography.form_conflict").getString(); return false;
        }
        boolean accepted = submit(action);
        if (accepted && inspector != Inspector.DRAWING && !(action instanceof MapEditorAction.Save) && !(action instanceof MapEditorAction.SaveDraft)) {
            String key = formKey(inspector, inspectedPageId);
            formDrafts.remove(key); formBaselines.remove(key); formInitials.remove(key); dirtyForms.remove(key);
            inspectedObject = null; values.clear(); formConflict = false;
        }
        return accepted;
    }

    private void buildInspector() {
        var bounds = layout.inspector(); row = bounds.top() + 20 - inspectorScroll;
        switch (inspector) {
            case DRAWING -> {
                caption(Component.translatable("screen.veiled.cartography." + tools.tool.name().toLowerCase(Locale.ROOT)).getString());
                action("screen.veiled.cartography.pick_color", () -> minecraft.gui.setScreen(new MapColorPickerScreen(this, tools.color, selected -> {
                    tools.color = selected; values.put("screen.veiled.cartography.color", "#%06X".formatted(selected & 0xFFFFFF));
                })));
                field("screen.veiled.cartography.color", Integer.toHexString(tools.color), 9, MapCanvasEditorScreen::color);
                action("screen.veiled.cartography.eyedropper", () -> { eyedropper = true; });
                action("screen.veiled.cartography.apply", () -> checked(() -> {
                    if (!color(value("color"))) throw new IllegalArgumentException();
                    tools.color = MapColorPickerScreen.parse(value("color"));
                }));
                action("screen.veiled.cartography.map_palette", () -> { showPalette = !showPalette; rebuildWidgets(); });
                if (showPalette) paletteInspector();
                action(showGrid ? "screen.veiled.cartography.grid_visible" : "screen.veiled.cartography.grid_hidden",
                    () -> { showGrid = !showGrid; rebuildWidgets(); });
                addRenderableWidget(new GridOpacitySlider(bounds.left() + 6, row, bounds.width() - 12, 20));
                row += 24;
                if (tools.tool == Tool.POLYGON && !tools.polygon.isEmpty()) {
                    action("screen.veiled.cartography.confirm_polygon", this::finishPolygon);
                    action("screen.veiled.cartography.cancel_polygon", () -> { cancelGesture(); rebuildWidgets(); });
                }
            }
            case PAGE -> pageInspector();
            case LABEL -> labelInspector();
            case LINK -> linkInspector();
            case PROJECTION -> projectionInspector();
            case REGIONS -> regionsInspector();
            case SETTINGS -> settingsInspector();
            case WORLD_BRUSH -> worldBrushInspector();
        }
        if (formConflict) {
            action("screen.veiled.cartography.keep_local_form", () -> {
                String key = formKey(inspector, inspectedPageId);
                inspectedObject = inspectorObject();
                formBaselines.put(key, inspectedObject);
                selectionRevision = documentRevision;
                formConflict = false; error = ""; rebuildWidgets();
            });
            action("screen.veiled.cartography.reload_form", () -> {
            if (inspector == Inspector.PROJECTION) resetCalibration();
            values.clear(); inspectedObject = inspectorObject(); selectionRevision = documentRevision; formConflict = false; error = ""; rebuildWidgets();
            });
        }
        inspectorContentHeight = row + inspectorScroll - bounds.top();
    }

    private void paletteInspector() {
        field("screen.veiled.cartography.palette_name", "", CartographyLimits.NAME_LENGTH, text -> true);
        action("screen.veiled.cartography.palette_save", () -> checked(() -> {
            if (value("palette_name").isBlank()) throw new IllegalArgumentException(Component.translatable("screen.veiled.cartography.required").getString());
            var palette = new HashMap<>(ClientMapEditorState.cartography().palette());
            palette.put(value("palette_name"), MapColorPickerScreen.parse(value("color"))); commit(new MapEditorAction.SetMapPalette(palette));
        }));
        action("screen.veiled.cartography.palette_remove", () -> {
            var palette = new HashMap<>(ClientMapEditorState.cartography().palette());
            palette.remove(value("palette_name")); commit(new MapEditorAction.SetMapPalette(palette));
        });
        ClientMapEditorState.cartography().palette().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
            actionLiteral(entry.getKey() + " #%06X".formatted(entry.getValue() & 0xFFFFFF), () -> {
                tools.color = entry.getValue(); values.put("screen.veiled.cartography.color", "#%06X".formatted(tools.color & 0xFFFFFF));
                values.put("screen.veiled.cartography.palette_name", entry.getKey()); rebuildWidgets();
            }));
    }

    private void pageInspector() {
        var page = source(); boolean creating = values.containsKey("new_page");
        field("screen.veiled.cartography.page_name", creating ? "" : page.displayName(), CartographyLimits.NAME_LENGTH, text -> !text.isBlank());
        fieldPair("screen.veiled.cartography.page_width", Integer.toString(page.width()), text -> integer(text) && Integer.parseInt(text) > 0 && Integer.parseInt(text) <= CartographyLimits.PAGE_DIMENSION,
            "screen.veiled.cartography.page_height", Integer.toString(page.height()), text -> integer(text) && Integer.parseInt(text) > 0 && Integer.parseInt(text) <= CartographyLimits.PAGE_DIMENSION);
        if (creating) {
            field("screen.veiled.cartography.origin_x", Double.toString(minecraft.player.getX()), 32, MapCanvasEditorScreen::finite);
            field("screen.veiled.cartography.origin_z", Double.toString(minecraft.player.getZ()), 32, MapCanvasEditorScreen::finite);
            field("screen.veiled.cartography.blocks_per_pixel", "1", 24, text -> finite(text) && Double.parseDouble(text) > 0);
            caption(Component.translatable("screen.veiled.cartography.origin_center").getString());
        }
        action(creating ? "screen.veiled.cartography.add_page" : "screen.veiled.cartography.rename_page", () -> checked(() -> {
            if (value("page_name").isBlank()) throw new IllegalArgumentException();
            String id = creating ? UUID.randomUUID().toString() : page.id();
            double scale = creating ? 1 / decimal("blocks_per_pixel") : 1;
            if (!Double.isFinite(scale) || scale <= 0) throw new IllegalArgumentException("Blocks per pixel must be positive");
            var projection = creating ? new MapProjection(decimal("origin_x"), decimal("origin_z"), number("page_width") / 2.0, number("page_height") / 2.0, scale, scale) : page.projection();
            if (commit(creating ? new MapEditorAction.AddPage(id, value("page_name"), number("page_width"), number("page_height"), projection) : new MapEditorAction.RenamePage(id, value("page_name")))) {
                values.clear(); if (creating) newPageId = id;
            }
        }));
        if (creating) return;
        action("screen.veiled.cartography.duplicate_page", () -> {
            String id = UUID.randomUUID().toString();
            String name = page.displayName().substring(0, Math.min(page.displayName().length(), CartographyLimits.NAME_LENGTH - 5)) + " copy";
            if (commit(new MapEditorAction.DuplicateMapPage(page.id(), id, name))) newPageId = id;
        });
        int pageIndex = ClientMapEditorState.cartography().pages().indexOf(page);
        if (pageIndex > 0) action("screen.veiled.cartography.page_earlier", () -> commit(new MapEditorAction.MoveMapPage(page.id(), pageIndex - 1)));
        if (pageIndex + 1 < ClientMapEditorState.cartography().pages().size()) action("screen.veiled.cartography.page_later", () -> commit(new MapEditorAction.MoveMapPage(page.id(), pageIndex + 1)));
        action("screen.veiled.cartography.dimensions", () -> checked(() -> commit(new MapEditorAction.SetPageDimensions(page.id(), number("page_width"), number("page_height")))));
        caption(Component.translatable("screen.veiled.cartography.resize_warning").getString());
        action("screen.veiled.cartography.crop", () -> checked(() -> confirmResize(MapEditorAction.SetPageDimensions.Mode.CROP)));
        action("screen.veiled.cartography.resample", () -> checked(() -> confirmResize(MapEditorAction.SetPageDimensions.Mode.RESAMPLE)));
        action("screen.veiled.cartography.copy_drawing", () -> { chooseCopy = true; showPages = true; showInspector = false; rebuildWidgets(); });
        action("screen.veiled.cartography.remove_page", () -> removePage(page));
        if (!incomingLinks(page.id()).isEmpty()) {
            action("screen.veiled.cartography.inspect_incoming_links", () -> inspectIncomingLinks(page));
            action("screen.veiled.cartography.redirect_incoming_links", () -> {
                deletingPageId = page.id(); chooseRedirect = true; showPages = true; showInspector = false; rebuildWidgets();
            });
        }
    }

    private void confirmResize(MapEditorAction.SetPageDimensions.Mode mode) {
        if (resizeAnalysis) return;
        var page = source();
        var action = new MapEditorAction.SetPageDimensions(page.id(), number("page_width"), number("page_height"), mode);
        var book = ClientMapEditorState.cartography();
        var view = ClientMapEditorState.view();
        long revision = view.draftRevision();
        resizeAnalysis = true;
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            var resized = CartographyEdits.resize(book, action).page(page.id());
            return Component.translatable("screen.veiled.cartography.resize_summary", page.width(), page.height(), resized.width(), resized.height(),
                paintedCells(page.drawing().pixels()), paintedCells(resized.drawing().pixels()), page.drawing().elements().size(), resized.drawing().elements().size(), page.hotspots().size(), resized.hotspots().size());
        }).whenComplete((summary, failure) -> minecraft.execute(() -> {
            resizeAnalysis = false;
            var current = ClientMapEditorState.view();
            if (current == null || !current.sessionId().equals(editorSession) || current.draftRevision() != revision
                    || minecraft.gui.screen() != this) return;
            if (failure != null) {
                error = failure.getCause() instanceof IllegalArgumentException cause && cause.getMessage() != null
                    ? cause.getMessage() : Component.translatable("screen.veiled.cartography.resize_analysis_failed").getString();
                return;
            }
            minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
                if (confirmed) commit(action); minecraft.gui.setScreen(this);
            }, Component.translatable(mode == MapEditorAction.SetPageDimensions.Mode.CROP ? "screen.veiled.cartography.crop" : "screen.veiled.cartography.resample"), summary) {
                @Override public boolean isPauseScreen() { return false; }
            });
        }));
    }
    private static long paintedCells(PixelLayer pixels) {
        return pixels.tiles().stream().mapToLong(tile -> Arrays.stream(tile.decode()).filter(color -> color != 0).count()).sum();
    }

    private void worldBrushInspector() {
        if (width < 560) brushDiameterBox = field("screen.veiled.cartography.brush_diameter", Integer.toString(tools.diameter), 2,
            text -> integer(text) && Integer.parseInt(text) >= 1 && Integer.parseInt(text) <= 16);
        field("screen.veiled.cartography.color", "#%06X".formatted(tools.color & 0xFFFFFF), 9, MapCanvasEditorScreen::color);
        action("screen.veiled.cartography.pick_color", () -> minecraft.gui.setScreen(new MapColorPickerScreen(this, tools.color, selected -> {
            tools.color = selected;
            values.put("screen.veiled.cartography.color", "#%06X".formatted(selected & 0xFFFFFF));
        })));
        action("screen.veiled.cartography.apply", () -> checked(() -> {
            if (!color(value("color"))) throw new IllegalArgumentException();
            tools.color = MapColorPickerScreen.parse(value("color"));
        }));
        var state = net.methanium.veiled.client.ClientWorldBrushState.get();
        if (state != null) {
            caption(Component.translatable("screen.veiled.cartography.brush_auto_accept", state.pageId(), state.cells()).getString());
            return;
        }
        action(brushOutline ? "screen.veiled.cartography.brush_outline" : "screen.veiled.cartography.brush_freehand", () -> { brushOutline = !brushOutline; rebuildWidgets(); });
        action(brushRestrictY ? "screen.veiled.cartography.brush_floor_on" : "screen.veiled.cartography.brush_floor_off", () -> { brushRestrictY = !brushRestrictY; rebuildWidgets(); });
        if (brushRestrictY) {
            int y = minecraft.player == null ? 0 : minecraft.player.blockPosition().getY();
            field("screen.veiled.cartography.min_y", Integer.toString(y - 2), 11, MapCanvasEditorScreen::integer);
            field("screen.veiled.cartography.max_y", Integer.toString(y + 2), 11, MapCanvasEditorScreen::integer);
        }
        action("screen.veiled.cartography.brush_start", () -> checked(() -> {
            if (brushDiameterBox != null) {
                String diameter = brushDiameterBox.getValue();
                if (!integer(diameter) || Integer.parseInt(diameter) < 1 || Integer.parseInt(diameter) > 16)
                    throw new IllegalArgumentException(Component.translatable("screen.veiled.cartography.brush_diameter_invalid").getString());
                tools.diameter = Integer.parseInt(diameter);
            }
            tools.color = MapColorPickerScreen.parse(value("color"));
            if (commit(new MapEditorAction.StartWorldBrush(source().id(), tools.color, tools.diameter, brushOutline, brushRestrictY,
                brushRestrictY ? number("min_y") : Integer.MIN_VALUE, brushRestrictY ? number("max_y") : Integer.MAX_VALUE))) {
                acceptingWorldBrush = false;
                returnTo(null);
                minecraft.gui.setScreen(null);
            }
        }));
    }
    private void labelInspector() {
        var selected = tools.selection.element(source());
        var label = selected instanceof MapElement.Label existing ? existing : null;
        field("screen.veiled.cartography.text", label == null ? "" : label.text(), CartographyLimits.LABEL_LENGTH, text -> !text.isBlank());
        field("screen.veiled.cartography.color", Integer.toHexString(label == null ? tools.color : label.color()), 9, MapCanvasEditorScreen::color);
        var style = label == null ? MapLabelStyle.DEFAULT : label.style();
        field("screen.veiled.cartography.label_category", style.category(), CartographyLimits.NAME_LENGTH, text -> true);
        field("screen.veiled.cartography.minimum_zoom", Double.toString(style.minimumZoom()), 24, text -> finite(text) && Double.parseDouble(text) >= 0 && Double.parseDouble(text) <= 32);
        field("screen.veiled.cartography.maximum_zoom", Double.toString(style.maximumZoom()), 24, text -> finite(text) && Double.parseDouble(text) >= 0 && Double.parseDouble(text) <= 32);
        field("screen.veiled.cartography.priority", Integer.toString(style.priority()), 11, MapCanvasEditorScreen::integer);
        action("screen.veiled.cartography.apply", () -> checked(() -> {
            if (selectionRevision != documentRevision) throw CartographyValidator.invalid("stale");
            if (value("text").isBlank() || !color(value("color"))) throw new IllegalArgumentException();
            var replacement = new MapElement.Label(label == null ? UUID.randomUUID().toString() : label.id(), label == null ? labelPosition : label.position(),
                value("text"), MapColorPickerScreen.parse(value("color")), new MapLabelStyle(value("label_category"), decimal("minimum_zoom"), decimal("maximum_zoom"), number("priority")));
            if (commit(label == null ? new MapEditorAction.AddMapElement(source().id(), replacement) : new MapEditorAction.ReplaceMapElement(source().id(), replacement)))
                setInspector(Inspector.DRAWING);
        }));
        if (label != null) action("screen.veiled.cartography.delete", this::deleteSelection);
    }
    private void openLink(MapHotspot hotspot) {
        sourceId = source().id(); link = hotspot;
        replacingLink = source().hotspots().stream().anyMatch(existing -> existing.id().equals(hotspot.id()));
        var action = (MapHotspotAction.OpenPage) hotspot.action(); targetId = action.pageId(); focus = replacingLink ? action.focus() : null;
        reciprocal = !replacingLink; setInspector(Inspector.LINK);
    }
    private void linkInspector() {
        if (link == null) return;
        field("screen.veiled.cartography.region_name", link.label(), CartographyLimits.NAME_LENGTH, text -> !text.isBlank());
        field("screen.veiled.cartography.priority", Integer.toString(link.priority()), 11, MapCanvasEditorScreen::integer);
        var target = ClientMapEditorState.cartography().page(targetId);
        caption(target == null ? "?" : target.displayName());
        action("screen.veiled.cartography.link_target", () -> { chooseTarget = true; showPages = true; showInspector = false; rebuildWidgets(); });
        action("screen.veiled.cartography.select_arrival", () -> { arrival = true; rebuildWidgets(); });
        if (focus != null) caption("%d, %d".formatted((int) focus.x(), (int) focus.y()));
        if (arrival) action("screen.veiled.cartography.return_source", () -> { arrival = false; rebuildWidgets(); });
        if (!replacingLink) action(reciprocal ? "screen.veiled.cartography.reverse_on" : "screen.veiled.cartography.reverse_off", () -> { reciprocal = !reciprocal; rebuildWidgets(); });
        action("screen.veiled.cartography.apply_link", () -> checked(this::applyLink));
        action("gui.cancel", () -> { link = null; arrival = chooseTarget = false; setInspector(Inspector.DRAWING); });
        if (replacingLink) action("screen.veiled.cartography.delete", this::deleteSelection);
    }
    private void applyLink() {
        var target = ClientMapEditorState.cartography().page(targetId);
        if (selectionRevision != documentRevision) throw CartographyValidator.invalid("stale");
        if (target == null) throw CartographyValidator.invalid("link");
        if (!CartographyValidator.inside(target, focus)) throw CartographyValidator.invalid("focus");
        if (value("region_name").isBlank()) throw new IllegalArgumentException();
        var next = new MapHotspot(link.id(), value("region_name"), link.polygon(), number("priority"), new MapHotspotAction.OpenPage(targetId, focus));
        MapEditorAction action = replacingLink ? new MapEditorAction.ReplaceMapHotspot(sourceId, next) : new MapEditorAction.AddMapHotspot(sourceId, next);
        if (reciprocal && !replacingLink) {
            int left = Math.clamp((int) focus.x() - 3, 0, target.width() - 1), top = Math.clamp((int) focus.y() - 3, 0, target.height() - 1);
            int right = Math.min(target.width(), left + 6), bottom = Math.min(target.height(), top + 6);
            var reverse = new MapHotspot(UUID.randomUUID().toString(), next.label(), List.of(new MapPoint(left, top), new MapPoint(right, top),
                new MapPoint(right, bottom), new MapPoint(left, bottom)), next.priority(), new MapHotspotAction.OpenPage(sourceId, MapPolygons.interiorPoint(link.polygon())));
            action = new MapEditorAction.AddReciprocalMapHotspot(sourceId, next, reverse);
        }
        if (commit(action)) { arrival = false; link = null; setInspector(Inspector.DRAWING); }
    }

    private void projectionInspector() {
        var page = source(); var player = minecraft.player;
        var projection = page.projection();
        if (player != null) {
            var point = projection.project(player.getX(), player.getZ());
            caption("X/Z %.1f, %.1f".formatted(player.getX(), player.getZ()));
            caption("Pixel %.1f, %.1f".formatted(point.x(), point.y()));
            caption(Component.translatable(CartographyValidator.inside(page, point) ? "screen.veiled.cartography.position_inside" : "screen.veiled.cartography.position_outside").getString());
            action("screen.veiled.cartography.center_marker", () -> {
                var marker = MapPlayerMarker.of(page, player.getX(), player.getY(), player.getZ(), player.getYRot());
                var bounds = layout.canvas(); transform = transform.center(marker.position(), (bounds.left() + bounds.right()) / 2.0, (bounds.top() + bounds.bottom()) / 2.0);
            });
            action("screen.veiled.cartography.center_origin", () -> checked(() -> commit(new MapEditorAction.SetPageProjection(page.id(),
                new MapProjection(player.getX(), player.getZ(), page.width() / 2.0, page.height() / 2.0,
                    projection.scaleX(), projection.scaleY(), projection.shearX(), projection.shearY())))));
        }
        field("screen.veiled.cartography.blocks_per_pixel", Double.toString(1 / Math.hypot(projection.scaleX(), projection.shearY())), 24,
            text -> finite(text) && Double.parseDouble(text) > 0);
        values.putIfAbsent("screen.veiled.cartography.orientation", Integer.toString(Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(projection.shearY(), projection.scaleX())) / 90) * 90, 360)));
        String direction = switch (number("orientation")) { case 90 -> "west"; case 180 -> "south"; case 270 -> "east"; default -> "north"; };
        action("screen.veiled.cartography." + direction + "_up", () -> {
            values.put("screen.veiled.cartography.orientation", Integer.toString((number("orientation") + 90) % 360)); rebuildWidgets();
        });
        action("screen.veiled.cartography.apply_scale", () -> checked(() -> {
            double blocks = decimal("blocks_per_pixel"), angle = Math.toRadians(number("orientation"));
            if (!Double.isFinite(blocks) || blocks <= 0) throw new IllegalArgumentException();
            var next = new MapProjection(projection.originX(), projection.originZ(), projection.offsetX(), projection.offsetY(),
                Math.cos(angle) / blocks, Math.cos(angle) / blocks, -Math.sin(angle) / blocks, Math.sin(angle) / blocks);
            CartographyValidator.requireValidProjection(next); commit(new MapEditorAction.SetPageProjection(page.id(), next));
        }));
        action(advancedCalibration ? "screen.veiled.cartography.calibration_affine" : "screen.veiled.cartography.calibration_two", () -> {
            advancedCalibration = !advancedCalibration; resetCalibration(); rebuildWidgets();
        });
        caption(Component.translatable("screen.veiled.cartography.calibration_pairs", calibrationWorld.size(), advancedCalibration ? 3 : 2).getString());
        for (int i = 0; i < calibrationWorld.size(); i++) {
            var world = calibrationWorld.get(i); var point = calibrationMap.get(i);
            caption("%.1f, %.1f > %.1f, %.1f".formatted(world.x(), world.z(), point.x(), point.y()));
        }
        action(calibrationPreview == null ? "screen.veiled.cartography.use_position" : "screen.veiled.cartography.verify_position", this::captureAnchor);
        if (calibrationPreview != null) {
            caption(Component.translatable("screen.veiled.cartography.calibration_preview").getString());
            double shear = Math.hypot(calibrationPreview.shearX(), calibrationPreview.shearY());
            double xScale = Math.hypot(calibrationPreview.scaleX(), calibrationPreview.shearY());
            double zScale = Math.hypot(calibrationPreview.scaleY(), calibrationPreview.shearX());
            caption(Component.translatable(shear > 1e-4 ? "screen.veiled.cartography.calibration_sheared" : "screen.veiled.cartography.calibration_no_shear",
                shear).getString());
            caption(Component.translatable("screen.veiled.cartography.calibration_scale_ratio", xScale, zScale).getString());
            if (poorCalibrationDistribution()) caption(Component.translatable("screen.veiled.cartography.calibration_poor_distribution").getString());
            for (int i = 0; i < verificationWorld.size(); i++) {
                var world = verificationWorld.get(i); var observed = verificationMap.get(i); var projected = calibrationPreview.project(world.x(), world.z());
                caption("%.1f, %.1f > %.1f, %.1f: %.2f cells".formatted(world.x(), world.z(), observed.x(), observed.y(), Math.hypot(projected.x() - observed.x(), projected.y() - observed.y())));
            }
            action("screen.veiled.cartography.apply_calibration", () -> {
                if (commit(new MapEditorAction.SetPageProjection(source().id(), calibrationPreview))) { resetCalibration(); rebuildWidgets(); }
            });
        }
        if (!calibrationWorld.isEmpty()) {
            action("screen.veiled.cartography.walk_calibration", () -> minecraft.gui.setScreen(null));
            action("gui.cancel", () -> { resetCalibration(); rebuildWidgets(); });
        }
        if (calibrating) caption(Component.translatable("screen.veiled.cartography.click_calibration").getString());
        if (!advancedCalibration) return;
        double[] initial = {projection.originX(), projection.originZ(), projection.offsetX(), projection.offsetY(), projection.scaleX(), projection.scaleY(), projection.shearX(), projection.shearY()};
        String[] names = {"origin_x", "origin_z", "offset_x", "offset_y", "scale_x", "scale_y", "shear_x", "shear_y"};
        for (int i = 0; i < names.length; i++) {
            field("screen.veiled.cartography." + names[i], Double.toString(initial[i]), 32, MapCanvasEditorScreen::finite);
        }
        action("screen.veiled.cartography.apply", () -> checked(() -> commit(new MapEditorAction.SetPageProjection(source().id(), manualProjection()))));
    }
    private MapProjection manualProjection() {
        var projection = new MapProjection(decimal("origin_x"), decimal("origin_z"), decimal("offset_x"), decimal("offset_y"), decimal("scale_x"), decimal("scale_y"), decimal("shear_x"), decimal("shear_y"));
        CartographyValidator.requireValidProjection(projection); return projection;
    }
    private void captureAnchor() {
        if (minecraft.player == null) return;
        worldX = minecraft.player.getX(); worldZ = minecraft.player.getZ(); calibrating = true; rebuildWidgets();
    }
    private void resetCalibration() {
        calibrating = false; calibrationPreview = null;
        calibrationWorld.clear(); calibrationMap.clear(); verificationWorld.clear(); verificationMap.clear();
    }
    private boolean poorCalibrationDistribution() {
        if (!advancedCalibration || calibrationWorld.size() != 3) return false;
        var a = calibrationWorld.get(0); var b = calibrationWorld.get(1); var c = calibrationWorld.get(2);
        double abX = b.x() - a.x(), abZ = b.z() - a.z();
        double acX = c.x() - a.x(), acZ = c.z() - a.z();
        double area = Math.abs(abX * acZ - acX * abZ);
        double scale = Math.max(Math.hypot(abX, abZ), Math.max(Math.hypot(acX, acZ), Math.hypot(c.x() - b.x(), c.z() - b.z())));
        return scale == 0 || area / (scale * scale) < 0.05;
    }
    private void calibrateAt(MapPoint point) {
        var world = new WorldXZ(worldX, worldZ);
        if (calibrationWorld.contains(world)) throw new IllegalArgumentException();
        if (calibrationPreview != null) {
            verificationWorld.add(world); verificationMap.add(point); calibrating = false; rebuildWidgets(); return;
        }
        var worlds = new ArrayList<>(calibrationWorld); worlds.add(world);
        var points = new ArrayList<>(calibrationMap); points.add(point);
        if (worlds.size() == (advancedCalibration ? 3 : 2)) {
            calibrationPreview = MapProjection.calibrate(worlds, points);
        }
        calibrationWorld.add(world); calibrationMap.add(point);
        calibrating = false; rebuildWidgets();
    }

    private void regionsInspector() {
        var page = source();
        caption(Component.translatable("screen.veiled.cartography.region_handles").getString());
        if (minecraft.player != null) {
            var player = minecraft.player;
            var book = ClientMapEditorState.cartography();
            String resolved = MapPageResolver.resolveOnOpen(book, page.id(), player.getX(), player.getY(), player.getZ());
            var resolvedPage = ClientMapEditorState.cartography().page(resolved);
            caption(Component.translatable("screen.veiled.cartography.resolves_to", resolvedPage == null ? "?" : resolvedPage.displayName()).getString());
            regionResolutionPosition = page.projection().project(player.getX(), player.getZ());
            regionResolutionPage = resolved;
            var preview = regionPreview(book, page);
            regionPreviewResolutionPage = preview == null ? null
                : MapPageResolver.resolveOnOpen(preview, page.id(), player.getX(), player.getY(), player.getZ());
            if (regionPreviewResolutionPage != null && !regionPreviewResolutionPage.equals(resolved)) {
                var nextPage = preview.page(regionPreviewResolutionPage);
                caption(Component.translatable("screen.veiled.cartography.preview_resolves_to", nextPage == null ? "?" : nextPage.displayName()).getString());
            }
        } else {
            regionResolutionPosition = null; regionResolutionPage = regionPreviewResolutionPage = null;
        }
        if (ClientMapEditorState.capturedRegionId() != null) {
            caption(Component.translatable("screen.veiled.cartography.first_captured").getString());
            action("screen.veiled.cartography.capture_second", this::captureRegion);
            action("screen.veiled.cartography.move_world", () -> minecraft.gui.setScreen(null));
            action("gui.cancel", () -> { ClientMapEditorState.capturedRegion(null, null, 0); rebuildWidgets(); });
            return;
        }
        action("screen.veiled.cartography.add_region", () -> { regionHandles.clear(); regionId = null; values.clear(); inspectedObject = inspectorObject(); formConflict = false; inspectorScroll = 0; rebuildWidgets(); });
        var region = page.worldRegions().stream().filter(candidate -> candidate.id().equals(regionId)).findFirst().orElse(null);
        field("screen.veiled.cartography.region_name", region == null ? page.displayName() : region.name(), CartographyLimits.NAME_LENGTH, text -> !text.isBlank());
        field("screen.veiled.cartography.priority", region == null ? "0" : Integer.toString(region.priority()), 11, MapCanvasEditorScreen::integer);
        if (region == null) action("screen.veiled.cartography.capture_first", this::captureRegion);
        var pos = minecraft.player.blockPosition();
        int[] coordinates = region == null ? new int[] {pos.getX(), pos.getY() - 2, pos.getZ(), pos.getX() + 16, pos.getY() + 3, pos.getZ() + 16}
            : new int[] {region.minX(), region.minY(), region.minZ(), region.maxX(), region.maxY(), region.maxZ()};
        fieldPair("screen.veiled.cartography.min_x", Integer.toString(coordinates[0]), pairedBoundsValid("min_x"),
            "screen.veiled.cartography.max_x", Integer.toString(coordinates[3]), pairedBoundsValid("max_x"));
        fieldPair("screen.veiled.cartography.min_y", Integer.toString(coordinates[1]), pairedBoundsValid("min_y"),
            "screen.veiled.cartography.max_y", Integer.toString(coordinates[4]), pairedBoundsValid("max_y"));
        fieldPair("screen.veiled.cartography.min_z", Integer.toString(coordinates[2]), pairedBoundsValid("min_z"),
            "screen.veiled.cartography.max_z", Integer.toString(coordinates[5]), pairedBoundsValid("max_z"));
        field("screen.veiled.cartography.footprint", region == null ? "" : formatVertices(region.footprint()), 2048, text -> {
            try { return text.isBlank() || !parseVertices(text).isEmpty(); } catch (IllegalArgumentException failure) { return false; }
        });
        if (regionHandles.canSplit()) action("screen.veiled.cartography.split_edge", () -> checked(() -> { updateRegionFootprint(regionHandles.split()); regionHandles.clear(); }));
        if (regionHandles.canRemove()) action("screen.veiled.cartography.remove_vertex", () -> checked(() -> { updateRegionFootprint(regionHandles.remove()); regionHandles.clear(); }));
        action("screen.veiled.cartography.apply", () -> checked(() -> {
            String id = region == null ? UUID.randomUUID().toString() : region.id();
            var replacement = new MapWorldRegion(id, value("region_name"), number("min_x"), number("min_y"), number("min_z"), number("max_x"), number("max_y"), number("max_z"), number("priority"), parseVertices(value("footprint")));
            if (!CartographyValidator.validRegion(replacement)) throw new IllegalArgumentException();
            var regions = new ArrayList<>(page.worldRegions());
            regions.removeIf(candidate -> candidate.id().equals(id)); regions.add(replacement);
            if (commit(new MapEditorAction.SetPageWorldRegions(page.id(), regions))) regionId = id;
        }));
        if (region != null) {
            action("screen.veiled.cartography.delete", () -> commit(new MapEditorAction.SetPageWorldRegions(page.id(), page.worldRegions().stream().filter(candidate -> !candidate.id().equals(region.id())).toList())));
            action("screen.veiled.cartography.use_gameplay_area", () -> confirm("screen.veiled.cartography.use_gameplay_area", new MapEditorAction.SetPlayArea(region.footprint().isEmpty()
                ? new net.methanium.veiled.map.RectangleArea(region.minX(), region.minZ(), region.maxX(), region.maxZ()) : new net.methanium.veiled.map.PolygonArea(region.footprint()))));
        }
        for (var candidate : page.worldRegions()) actionLiteral(candidate.name(), () -> { regionHandles.clear(); regionId = candidate.id(); values.clear(); inspectedObject = inspectorObject(); formConflict = false; inspectorScroll = 0; rebuildWidgets(); });
    }
    private Predicate<String> pairedBoundsValid(String key) {
        return text -> {
            if (!integer(text)) return false;
            String opposite = value((key.startsWith("min_") ? "max_" : "min_") + key.substring(4));
            return opposite == null || !integer(opposite) || (key.startsWith("min_")
                ? Integer.parseInt(text) < Integer.parseInt(opposite) : Integer.parseInt(text) > Integer.parseInt(opposite));
        };
    }
    private static List<MapPoint> parseVertices(String text) {
        if (text.isBlank()) return List.of();
        var vertices = new ArrayList<MapPoint>();
        for (String pair : text.split(";")) {
            String[] coordinates = pair.trim().split(",");
            if (coordinates.length != 2) throw new IllegalArgumentException("Enter X,Z pairs separated by semicolons");
            vertices.add(new MapPoint(Double.parseDouble(coordinates[0].trim()), Double.parseDouble(coordinates[1].trim())));
        }
        return new net.methanium.veiled.map.PolygonArea(vertices).vertices();
    }
    private static String formatVertices(List<MapPoint> vertices) {
        return vertices.stream().map(p -> p.x() + "," + p.y()).collect(java.util.stream.Collectors.joining("; "));
    }
    private List<MapPoint> regionFootprint(MapWorldRegion region) {
        String text = value("footprint");
        return text == null || text.isBlank() ? region.outline() : parseVertices(text);
    }
    private void updateRegionFootprint(List<MapPoint> points) {
        if (points == null) throw new IllegalArgumentException("This edit would create an invalid or non-orthogonal footprint");
        values.put("screen.veiled.cartography.footprint", formatVertices(points));
        values.put("screen.veiled.cartography.min_x", Integer.toString((int) Math.floor(points.stream().mapToDouble(MapPoint::x).min().orElseThrow())));
        values.put("screen.veiled.cartography.max_x", Integer.toString((int) Math.ceil(points.stream().mapToDouble(MapPoint::x).max().orElseThrow())));
        values.put("screen.veiled.cartography.min_z", Integer.toString((int) Math.floor(points.stream().mapToDouble(MapPoint::y).min().orElseThrow())));
        values.put("screen.veiled.cartography.max_z", Integer.toString((int) Math.ceil(points.stream().mapToDouble(MapPoint::y).max().orElseThrow())));
        rebuildPages = true;
    }
    private boolean selectRegion(MouseButtonEvent event) {
        if (inspector != Inspector.REGIONS || arrival) return false;
        var selected = page().worldRegions().stream().filter(region -> region.id().equals(regionId)).findFirst().orElse(null);
        if (selected != null) {
            try {
                if (regionHandles.begin(regionFootprint(selected), page().projection(), transform, event.x(), event.y())) {
                    if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) { regionHandles.dragging = false; rebuildPages = true; }
                    return true;
                }
            } catch (IllegalArgumentException failure) { error = failure.getMessage(); return true; }
        }
        var point = transform.toCanvas(event.x(), event.y());
        var region = page().worldRegions().stream().sorted(Comparator.comparingInt(MapWorldRegion::priority).reversed().thenComparing(MapWorldRegion::id))
            .filter(candidate -> MapPolygons.contains(candidate.outline().stream().map(p -> page().projection().project(p.x(), p.y())).toList(), point)).findFirst().orElse(null);
        if (region != null && region.id().equals(regionId)) return true;
        if (region != null) { regionHandles.clear(); regionId = region.id(); values.clear(); inspectedObject = inspectorObject(); formConflict = false; inspectorScroll = 0; rebuildWidgets(); }
        else if (regionId == null && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            var world = page().projection().unproject(point); regionStart = new MapPoint(Math.floor(world.x()), Math.floor(world.z()));
        }
        return true;
    }
    private void drawRegion(double x, double y) {
        var world = page().projection().unproject(transform.toCanvas(x, y));
        double left = Math.min(regionStart.x(), Math.floor(world.x())), right = Math.max(regionStart.x(), Math.floor(world.x()));
        double top = Math.min(regionStart.y(), Math.floor(world.z())), bottom = Math.max(regionStart.y(), Math.floor(world.z()));
        if (left < right && top < bottom) updateRegionFootprint(List.of(new MapPoint(left, top), new MapPoint(right, top), new MapPoint(right, bottom), new MapPoint(left, bottom)));
    }
    private void actionLiteral(String text, Runnable action) {
        var bounds = layout.inspector();
        var button = addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(text, bounds.width() - 24)), ignored -> action.run())
            .bounds(bounds.left() + 6, row, bounds.width() - 12, 20).build());
        button.visible = row >= bounds.top() + 18 && row + 20 <= bounds.bottom() - 4; row += 24;
    }
    private void captureRegion() {
        checked(() -> {
            String pending = ClientMapEditorState.capturedRegionId();
            if (pending != null) {
                if (commit(new MapEditorAction.CaptureMapCorner(ClientMapEditorState.capturedRegionPage(), pending, false, ClientMapEditorState.capturedRegionPriority(), ClientMapEditorState.capturedRegionName()))) {
                    ClientMapEditorState.capturedRegion(null, null, 0); rebuildWidgets();
                }
            } else {
                String id = UUID.randomUUID().toString(); int priority = number("priority"); String name = value("region_name");
                if (name.isBlank()) throw new IllegalArgumentException();
                if (commit(new MapEditorAction.CaptureMapCorner(source().id(), id, true, priority, name))) {
                    ClientMapEditorState.capturedRegion(id, source().id(), priority); ClientMapEditorState.capturedRegionName(name);
                    ClientMapEditorState.capturedRegionCorner(minecraft.player.blockPosition());
                    inspectorScroll = 0;
                    minecraft.gui.setScreen(null);
                }
            }
        });
    }
    private void settingsInspector() {
        var book = ClientMapEditorState.cartography();
        caption(Component.translatable("screen.veiled.cartography.global_settings").getString());
        action("screen.veiled.cartography.preview_player", this::previewAtPlayer);
        action("screen.veiled.cartography.preview_choose_position", () -> {
            selectingPreviewPosition = true; showPages = showInspector = false; rebuildWidgets();
        });
        action(showReferenceMarkers ? "screen.veiled.cartography.references_on" : "screen.veiled.cartography.references_off",
            () -> { showReferenceMarkers = !showReferenceMarkers; rebuildWidgets(); });
        action("screen.veiled.cartography.editor_groups", () -> { showGroupControls = !showGroupControls; rebuildWidgets(); });
        if (showGroupControls) {
            action("screen.veiled.cartography.paint_" + (showPaint ? "visible" : "hidden"), () -> { showPaint = !showPaint; cancelGesture(); rebuildWidgets(); });
            action("screen.veiled.cartography.paint_" + (lockPaint ? "locked" : "editable"), () -> { lockPaint = !lockPaint; cancelGesture(); rebuildWidgets(); });
            action("screen.veiled.cartography.labels_" + (showLabels ? "visible" : "hidden"), () -> { showLabels = !showLabels; tools.selection.id = null; rebuildWidgets(); });
            action("screen.veiled.cartography.labels_" + (lockLabels ? "locked" : "editable"), () -> { lockLabels = !lockLabels; tools.selection.id = null; rebuildWidgets(); });
            action("screen.veiled.cartography.links_" + (showLinks ? "visible" : "hidden"), () -> { showLinks = !showLinks; tools.selection.id = null; rebuildWidgets(); });
            action("screen.veiled.cartography.links_" + (lockLinks ? "locked" : "editable"), () -> { lockLinks = !lockLinks; tools.selection.id = null; rebuildWidgets(); });
            book.pages().stream().flatMap(page -> page.drawing().elements().stream()).map(element -> ((MapElement.Label) element).style().category())
                .filter(category -> !category.isBlank()).distinct().sorted().forEach(category -> actionLiteral(Component.translatable("screen.veiled.cartography.category_" + (hiddenLabelCategories.contains(category) ? "hidden" : "visible"), category).getString(), () -> {
                    if (!hiddenLabelCategories.add(category)) hiddenLabelCategories.remove(category); tools.selection.id = null; rebuildWidgets();
                }));
        }
        action("screen.veiled.cartography.link_graph", () -> minecraft.gui.setScreen(new CartographyLinksScreen(this, (pageId, hotspotId) -> {
            pendingIssue = new net.methanium.veiled.network.view.MapEditorIssueView(net.methanium.veiled.map.validation.IssueSeverity.WARNING, "", "", List.of(), "cartography", null, null,
                new CartographyIssueTarget(pageId, hotspotId == null ? "" : hotspotId, hotspotId == null ? "page" : "hotspots"));
        })));
        for (var issue : ClientMapEditorState.view().issues()) if (issue.category().equals("cartography"))
            actionLiteral(Component.translatable("validation.veiled." + issue.code(), issue.arguments().toArray()).getString(), () -> focusIssue(issue));
        action(book.automaticPageSelection() ? "screen.veiled.cartography.auto_on" : "screen.veiled.cartography.auto_off",
            () -> commit(new MapEditorAction.SetMapSettings(!book.automaticPageSelection(), book.fallback())));
        action(book.fallback() == CartographyDefinition.PageFallback.BASE_PAGE ? "screen.veiled.cartography.fallback_base" : "screen.veiled.cartography.fallback_last",
            () -> commit(new MapEditorAction.SetMapSettings(book.automaticPageSelection(), book.fallback() == CartographyDefinition.PageFallback.BASE_PAGE
                ? CartographyDefinition.PageFallback.LAST_OPENED : CartographyDefinition.PageFallback.BASE_PAGE)));
        action("screen.veiled.cartography.set_base", () -> commit(new MapEditorAction.SetBasePage(source().id())));
        action("screen.veiled.cartography.disable", () -> confirm("screen.veiled.cartography.disable", new MapEditorAction.DisableMap()));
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
        if (fillCancellation != null) { fillCancellation.set(true); fillCancellation = null; }
        tools.cancel(); panning = false;
        regionHandles.clear();
        regionStart = null;
        ClientMapEditorState.pendingStroke(List.of());
    }
    private void applyBrushDiameter() {
        if (brushDiameterBox == null) return;
        String input = brushDiameterBox.getValue();
        if (integer(input) && Integer.parseInt(input) >= 1 && Integer.parseInt(input) <= 16) {
            tools.diameter = Integer.parseInt(input);
            values.put("screen.veiled.cartography.brush_diameter", input);
            error = "";
        } else error = Component.translatable("screen.veiled.cartography.brush_diameter_invalid").getString();
    }
    private void addBrushDiameterControl(int x) {
        var box = new EditBox(font, x, 32, 48, 20, Component.translatable("screen.veiled.cartography.brush_diameter"));
        box.setMaxLength(2);
        box.setValue(Integer.toString(tools.diameter));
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
        if (event.isEscape() && (calibrating || eyedropper || !tools.pixels().isEmpty() || !tools.polygon.isEmpty())) {
            cancelGesture(); calibrating = eyedropper = false; rebuildWidgets(); return true;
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
        if (ClientMapEditorState.cartographyReady() && !sizeCalculationPending
                && sizeCalculationRevision != view.cartography().revision()) {
            long revision = view.cartography().revision();
            var snapshot = ClientMapEditorState.cartography();
            sizeCalculationPending = true;
            java.util.concurrent.CompletableFuture.supplyAsync(() -> sizeBudget.encodedSize(snapshot)).whenComplete((bytes, failure) ->
                minecraft.execute(() -> {
                    sizeCalculationPending = false;
                    var current = ClientMapEditorState.view();
                    if (current != null && current.cartography().revision() == revision) {
                        sizeCalculationRevision = revision;
                        sizeBytes = failure == null ? bytes : -1;
                    }
                }));
        }
        var brush = net.methanium.veiled.client.ClientWorldBrushState.get();
        if (brush != seenBrush) {
            if ((brush == null) != (seenBrush == null)) rebuildPages = true;
            seenBrush = brush;
        }
        if (brush == null) acceptingWorldBrush = false;
        boolean editable = !view.saving() && !CartographyEditClient.pending() && (!configured || ClientMapEditorState.cartographyReady());
        boolean canSave = editable && !formDirty && dirtyForms.isEmpty() && !formConflict && !hasActiveGesture()
            && !ClientMapEditorState.hasPendingMapEditorFields() && !ClientMapEditorState.hasMapEditorFieldConflicts();
        if (undo != null) {
            undo.active = view.cartography().canUndo() && editable;
            redo.active = view.cartography().canRedo() && editable;
            save.active = canSave; saveDraft.active = canSave;
            undo.setTooltip(Tooltip.create(Component.translatable("screen.veiled.map_editor.undo")));
            Component saveTooltip = formConflict ? Component.translatable("screen.veiled.cartography.form_conflict")
                : ClientMapEditorState.hasMapEditorFieldConflicts() ? Component.translatable("screen.veiled.cartography.map_editor_conflict")
                : ClientMapEditorState.hasPendingMapEditorFields() ? Component.translatable("screen.veiled.cartography.map_editor_pending")
                : formDirty || !dirtyForms.isEmpty() ? Component.translatable("screen.veiled.cartography.apply_before_save")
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
            if (inspectedObject != null && !Objects.equals(inspectedObject, current) && !values.isEmpty()) formConflict = true;
            else { inspectedObject = current; selectionRevision = documentRevision; }
            rebuildPages = true;
        }
        if (configured != view.cartography().configured()) {
            documentRevision = view.draftRevision(); inspector = Inspector.DRAWING; arrival = false; link = null; values.clear(); rebuildPages = true;
        }
        if (page() != null && !page().id().equals(transformedPage)) { cancelGesture(); syncTransform(); rebuildPages = true; }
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
        return resizeAnalysis || fillCancellation != null || !tools.pixels().isEmpty() || !tools.polygon.isEmpty() || calibrating
            || regionStart != null || regionHandles.dragging || eyedropper || arrival || chooseTarget || chooseCopy || chooseRedirect
            || selectingPreviewPosition;
    }
    private MapPoint point(double x, double y) {
        var point = transform.toCanvas(x, y); var page = page();
        return new MapPoint(Math.clamp(Math.floor(point.x()), 0, page.width() - 1), Math.clamp(Math.floor(point.y()), 0, page.height() - 1));
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (getFocused() == brushDiameterBox && (event.x() < brushDiameterBox.getX() || event.x() >= brushDiameterBox.getX() + brushDiameterBox.getWidth()
                || event.y() < brushDiameterBox.getY() || event.y() >= brushDiameterBox.getY() + brushDiameterBox.getHeight())) applyBrushDiameter();
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && showPages && pages.beginDrag(event.x(), event.y())) return true;
        if (page() == null || transform == null || !layout.canvas().contains(event.x(), event.y()))
            return super.mouseClicked(event, doubleClick);
        setFocused(null);
        if (event.button() == InputConstants.MOUSE_BUTTON_MIDDLE || tools.tool == Tool.PAN && inspector != Inspector.REGIONS && !calibrating && !arrival) { panning = true; return true; }
        if (!ClientMapEditorState.cartographyReady() || CartographyEditClient.pending() || fillCancellation != null) return true;
        if (selectRegion(event)) return true;
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick);
        var raw = transform.toCanvas(event.x(), event.y());
        if (raw.x() < 0 || raw.y() < 0 || raw.x() >= page().width() || raw.y() >= page().height()) return true;
        MapPoint point = point(event.x(), event.y());
        if (selectingPreviewPosition) {
            var world = page().projection().unproject(point);
            previewAt(new CartographyViewSource.WorldPosition(world.x(), minecraft.player == null ? 0 : minecraft.player.getY(),
                world.z(), minecraft.player == null ? 0 : minecraft.player.getYRot()));
            return true;
        }
        if (arrival) { focus = point; rebuildWidgets(); return true; }
        if (showReferenceMarkers) {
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
        if (calibrating) { checked(() -> calibrateAt(point)); return true; }
        if (eyedropper) {
            int sampled = page().drawing().pixels().sample((int) point.x(), (int) point.y());
            if (sampled != 0) { tools.color = sampled; values.put("screen.veiled.cartography.color", "#%06X".formatted(sampled & 0xFFFFFF)); }
            eyedropper = false; rebuildWidgets(); return true;
        }
        boolean labelTool = tools.tool == Tool.TEXT, linkTool = tools.tool == Tool.HOTSPOT || tools.tool == Tool.POLYGON;
        if (labelTool && (lockLabels || !showLabels) || linkTool && (lockLinks || !showLinks)
                || tools.tool != Tool.SELECT && !labelTool && !linkTool && (lockPaint || !showPaint)) return true;
        if (tools.tool == Tool.TEXT) {
            tools.selection.id = null; labelPosition = point; setInspector(Inspector.LABEL); return true;
        }
        if (tools.tool == Tool.FILL) { fillAt(point); return true; }
        var selectable = overlayPage(page(), true, !lockLabels && showLabels, !lockLinks && showLinks);
        checked(() -> tools.begin(selectable, point, new MapPoint(event.x(), event.y()), transform.scale(), doubleClick));
        if (tools.tool == Tool.SELECT) {
            var hotspot = tools.selection.hotspot(page());
            if (hotspot != null) openLink(hotspot);
            else if (tools.selection.element(page()) != null) setInspector(Inspector.LABEL);
            else setInspector(Inspector.DRAWING);
        } else if (tools.tool == Tool.POLYGON) rebuildWidgets();
        return true;
    }
    private void fillAt(MapPoint point) {
        var snapshot = page();
        var view = ClientMapEditorState.view();
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        fillCancellation = cancelled;
        int color = tools.color;
        java.util.concurrent.CompletableFuture.supplyAsync(() -> PixelPainting.fill(snapshot.drawing().pixels(),
            snapshot.width(), snapshot.height(), (int) point.x(), (int) point.y(), color, 32_000_000, cancelled::get))
            .whenComplete((spans, failure) -> minecraft.execute(() -> {
                if (fillCancellation != cancelled) return;
                fillCancellation = null;
                var current = ClientMapEditorState.view();
                if (cancelled.get() || current == null || !current.sessionId().equals(view.sessionId())
                        || current.draftRevision() != view.draftRevision()) return;
                if (failure != null) { error = Component.translatable("screen.veiled.cartography.fill_too_large").getString(); return; }
                if (!spans.isEmpty()) commit(new MapEditorAction.PaintMapPixels(snapshot.id(), spans));
            }));
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (panning && transform != null) { transform = transform.pan(dx, dy); return true; }
        if (regionStart != null) { drawRegion(event.x(), event.y()); return true; }
        if (regionHandles.dragging) {
            var points = regionHandles.drag(page().projection(), transform, event.x(), event.y());
            if (points != null) updateRegionFootprint(points);
            return true;
        }
        if (ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending() && transform != null && page() != null && !arrival) {
            try { if (tools.drag(page(), point(event.x(), event.y()), transform.scale())) return true; }
            catch (IllegalArgumentException failure) { cancelGesture(); error = failure.getMessage(); }
        }
        return super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (showPages && pages.endDrag(event.x(), event.y())) return true;
        if (panning) { panning = false; return true; }
        if (regionStart != null) { drawRegion(event.x(), event.y()); regionStart = null; rebuildWidgets(); return true; }
        if (regionHandles.dragging) { regionHandles.finish(); rebuildWidgets(); return true; }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && ClientMapEditorState.cartographyReady() && transform != null && page() != null && !arrival) {
            // Include the final cursor cell even when no intermediate drag event arrived.
            try { if (layout.canvas().contains(event.x(), event.y())) tools.drag(page(), point(event.x(), event.y()), transform.scale()); }
            catch (IllegalArgumentException failure) { cancelGesture(); error = failure.getMessage(); return true; }
            var action = tools.release(page(), new MapPoint(event.x(), event.y()), transform.scale());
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
        if (commit(action)) { tools.selection.id = null; link = null; arrival = false; setInspector(Inspector.DRAWING); }
    }
    private void finishPolygon() {
        if (source() == null || !tools.finishPolygon()) { error = Component.translatable("validation.veiled.cartography.polygon").getString(); return; }
        openLink(new MapHotspot(UUID.randomUUID().toString(), source().displayName(), List.copyOf(tools.polygon), 0,
            new MapHotspotAction.OpenPage(source().id(), MapPolygons.interiorPoint(tools.polygon)))); tools.polygon.clear();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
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
            if (inspector == Inspector.PROJECTION && calibrationPreview != null) page = CartographyEdits.projection(page, calibrationPreview);
            else if (inspector == Inspector.PROJECTION && advancedCalibration && !calibrating) {
                try { page = CartographyEdits.projection(page, manualProjection()); }
                catch (IllegalArgumentException | VeiledOperationException ignored) { }
            }
            List<PixelSpan> spans = tools.pixels(); var pending = CartographyEditClient.pixelPreview();
            var brush = net.methanium.veiled.client.ClientWorldBrushState.get();
            if (spans.isEmpty() && brush != null && brush.pageId().equals(page.id())) spans = brush.preview();
            if (spans.isEmpty() && pending != null && pending.pageId().equals(page.id())) spans = pending.spans();
            if (spans.isEmpty() && layout.canvas().contains(mouseX, mouseY) && showPaint && !lockPaint
                    && (tools.tool == Tool.DRAW || tools.tool == Tool.ERASER || tools.tool == Tool.LINE
                        || tools.tool == Tool.OUTLINE || tools.tool == Tool.RECTANGLE)) {
                var cursor = transform.toCanvas(mouseX, mouseY);
                if (cursor.x() >= 0 && cursor.y() >= 0 && cursor.x() < page.width() && cursor.y() < page.height()) {
                    var footprint = new PixelStroke(page.width(), page.height(), tools.diameter,
                        tools.tool == Tool.ERASER ? 0 : tools.color);
                    footprint.segment(point(mouseX, mouseY), point(mouseX, mouseY));
                    spans = footprint.spans(CartographyLimits.PIXEL_SPANS);
                }
            }
            List<MapPoint> polygon = tools.movedPolygon.isEmpty() ? tools.polygon : tools.movedPolygon;
            if (inspector == Inspector.LINK && !arrival && link != null && tools.movedPolygon.isEmpty()) {
                var closed = new ArrayList<>(link.polygon()); closed.add(link.polygon().getFirst()); polygon = closed;
            }
            MapElement preview = tools.preview != null ? tools.preview : CartographyEditClient.preview();
            if (preview == null && inspector == Inspector.LABEL && selectionRevision == documentRevision && !value("text").isBlank() && color(value("color"))
                    && finite(value("minimum_zoom")) && finite(value("maximum_zoom")) && integer(value("priority"))) {
                var selected = tools.selection.element(source());
                var label = selected instanceof MapElement.Label existing ? existing : null;
                if (label != null || labelPosition != null) preview = new MapElement.Label(label == null ? "preview" : label.id(), label == null ? labelPosition : label.position(),
                    value("text"), MapColorPickerScreen.parse(value("color")), new MapLabelStyle(value("label_category"), decimal("minimum_zoom"), decimal("maximum_zoom"), number("priority")));
            }
            page = overlayPage(page, showPaint, showLabels, showLinks);
            MapCanvasRenderer.render(graphics, page, transform, new MapRenderOptions(showLinks, showGrid, arrival ? null : tools.selection.id,
                showLabels ? preview : null, arrival ? List.of() : polygon, minecraft.player, showPaint ? spans : List.of(), gridOpacity), bounds);
            if (showReferenceMarkers && !arrival) renderReferenceMarkers(graphics, page, bounds);
            if (arrival && focus != null) {
                graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
                var position = transform.toScreen(focus); graphics.fill((int) position.x() - 3, (int) position.y() - 3, (int) position.x() + 4, (int) position.y() + 4, 0xFFE46820);
                graphics.disableScissor();
            }
            if (inspector == Inspector.REGIONS) renderRegions(graphics, page, bounds);
            if (inspector == Inspector.PROJECTION) {
                graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
                for (int i = 0; i < calibrationMap.size(); i++) {
                    var position = transform.toScreen(calibrationMap.get(i));
                    graphics.fill((int) position.x() - 2, (int) position.y() - 2, (int) position.x() + 3, (int) position.y() + 3, 0xFF367FA0);
                    graphics.text(font, Integer.toString(i + 1), (int) position.x() + 5, (int) position.y(), 0xFF367FA0, false);
                }
                if (calibrationPreview != null) for (int i = 0; i < verificationMap.size(); i++) {
                    var world = verificationWorld.get(i);
                    var actual = transform.toScreen(verificationMap.get(i)); var projected = transform.toScreen(calibrationPreview.project(world.x(), world.z()));
                    MapCanvasRenderer.line(graphics, actual, projected, 0xFFE46820);
                    graphics.outline((int) actual.x() - 3, (int) actual.y() - 3, 7, 7, 0xFFE46820);
                }
                if (calibrationPreview != null) for (var world : calibrationWorld) {
                    var existing = transform.toScreen(source().projection().project(world.x(), world.z()));
                    var proposed = transform.toScreen(calibrationPreview.project(world.x(), world.z()));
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
        if (layout.pages() != null) graphics.text(font, Component.translatable(chooseTarget ? "screen.veiled.cartography.link_target"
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
            if (formDirty || !dirtyForms.isEmpty()) syncStatus += " | " + Component.translatable("screen.veiled.cartography.local_input").getString();
            if (!view.editorNames().isEmpty()) syncStatus += " | " + Component.translatable("screen.veiled.cartography.editors_present",
                String.join(", ", view.editorNames())).getString();
            if (sizeBytes >= 0) syncStatus += " | " + Component.translatable("screen.veiled.cartography.size_budget",
                sizeBytes / 1024, CartographyLimits.DOCUMENT_BYTES / 1024).getString();
        }
        graphics.text(font, font.plainSubstrByWidth(status, width - 12), 6, height - 23, 0xFFDCCDA7, false);
        graphics.text(font, font.plainSubstrByWidth(syncStatus, width - 12), 6, height - 11, 0xFFDCCDA7, false);
    }
    private void renderReferenceMarkers(GuiGraphicsExtractor graphics, MapPage page, UiRect bounds) {
        graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        for (var marker : CartographyReferenceMarker.from(ClientMapEditorState.view())) {
            var projected = page.projection().project(marker.position().x(), marker.position().y());
            var screen = transform.toScreen(projected);
            int color = switch (marker.kind()) {
                case DAY_SPAWN -> 0xFFE9B949;
                case HOUSE -> 0xFF53B7A5;
                case MEETING_SEAT, MEETING_AREA -> 0xFF7F91D0;
                case EXECUTION -> 0xFFE16D69;
            };
            if (marker.radius() > 0) {
                var ring = new ArrayList<MapPoint>();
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
    private CartographyDefinition regionPreview(CartographyDefinition book, MapPage page) {
        if (!integer(value("min_x")) || !integer(value("min_y")) || !integer(value("min_z"))
                || !integer(value("max_x")) || !integer(value("max_y")) || !integer(value("max_z")) || !integer(value("priority"))) return null;
        try {
            var current = page.worldRegions().stream().filter(candidate -> candidate.id().equals(regionId)).findFirst().orElse(null);
            var replacement = new MapWorldRegion(regionId == null ? "preview_region" : regionId, value("region_name"), number("min_x"), number("min_y"), number("min_z"),
                number("max_x"), number("max_y"), number("max_z"), number("priority"), parseVertices(value("footprint")));
            if (!CartographyValidator.validRegion(replacement)) return null;
            var regions = new ArrayList<>(page.worldRegions());
            if (current != null) regions.remove(current);
            regions.add(replacement);
            var updatedPage = CartographyEdits.regions(page, regions);
            return CartographyEdits.replacePage(book, updatedPage);
        } catch (IllegalArgumentException | VeiledOperationException ignored) { return null; }
    }
    private void renderRegions(GuiGraphicsExtractor graphics, MapPage page, UiRect bounds) {
        graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        if (regionId == null && value("footprint") != null && !value("footprint").isBlank()) {
            try { MapCanvasRenderer.outline(graphics, transform, parseVertices(value("footprint")).stream().map(p -> page.projection().project(p.x(), p.y())).toList(), 0xFFE46820, true); }
            catch (IllegalArgumentException ignored) { }
        }
        for (var region : page.worldRegions()) {
            var projection = page.projection();
            var points = region.outline();
            if (region.id().equals(regionId)) {
                try { points = regionFootprint(region); } catch (IllegalArgumentException ignored) { }
            }
            var projected = points.stream().map(p -> projection.project(p.x(), p.y())).toList();
            int color = region.id().equals(regionId) ? 0xFFE46820 : 0xFF000000 | (Objects.hash(region.priority(), region.id()) & 0x7F7F7F) | 0x606060;
            if (ClientMapEditorState.view().issues().stream().anyMatch(issue -> issue.cartography() != null
                    && issue.cartography().pageId().equals(page.id()) && issue.cartography().objectId().equals(region.id()))) color = 0xFFD43A30;
            MapCanvasRenderer.outline(graphics, transform, projected, color, true);
            var label = transform.toScreen(projected.getFirst());
            graphics.text(font, region.name() + " [" + region.priority() + "]", (int) label.x() + 5, (int) label.y() + 5, color, false);
        }
        if (regionResolutionPosition != null) {
            var point = transform.toScreen(regionResolutionPosition);
            int color = page.id().equals(regionResolutionPage) ? 0xFF55C878 : 0xFFE46820;
            graphics.fill((int) point.x() - 5, (int) point.y() - 1, (int) point.x() + 6, (int) point.y() + 2, color);
            graphics.fill((int) point.x() - 1, (int) point.y() - 5, (int) point.x() + 2, (int) point.y() + 6, color);
            if (regionPreviewResolutionPage != null && !regionPreviewResolutionPage.equals(regionResolutionPage))
                graphics.outline((int) point.x() - 7, (int) point.y() - 7, 15, 15, 0xFFB747D4);
        }
        graphics.disableScissor();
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
    @Override public void onClose() { cancelGesture(); super.onClose(); }
}
