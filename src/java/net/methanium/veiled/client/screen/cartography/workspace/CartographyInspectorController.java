package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.editor.*;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.cartography.ClientEditorOverlays;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.ObjectKind;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState.Inspector;

final class CartographyInspectorController {
    interface Navigation {
        long documentRevision();
        void documentRevision(long revision);
        void resetScroll();
        void clearError();
        void refresh();
        void cancelGesture();
        void syncTransform();
        void centerCanvas(MapPoint point);
        void confirmRedirect(String pageId, String destinationId);
        void commit(MapEditorAction action);
        void confirm(String key, MapEditorAction action);
    }

    private final Supplier<MapPage> page;
    private String newPageId;
    private boolean creatingPage;
    private boolean showPages, showInspector = true, chooseCopy, chooseRedirect;
    private String deletingPageId;
    private final CartographyProjectionInspector projectionInspector;
    private final Navigation navigation;
    private final CartographyInspectorFormHost formHost;
    private final MapCanvasToolController tools;
    private final CartographyElementInspector elementInspector;
    private final CartographyRegionInspector regionInspector;
    private Object inspectedObject;
    private ClientEditorOverlays.Pinned observedObject;
    private String inspectedPageId;
    private boolean formConflict;


    CartographyInspectorController(Supplier<MapPage> page,
            CartographyInspectorFormHost formHost, MapCanvasToolController tools,
            CartographyElementInspector elementInspector, CartographyRegionInspector regionInspector,
            CartographyProjectionInspector projectionInspector, Navigation navigation) {
        this.page = page; this.formHost = formHost; this.tools = tools;
        this.elementInspector = elementInspector; this.regionInspector = regionInspector;
        this.projectionInspector = projectionInspector; this.navigation = navigation;
    }
    Inspector inspector() { return ClientMapEditorState.cartographyWorkspace().inspector(); }
    boolean creatingPage() { return creatingPage; }
    boolean showingPages() { return showPages; }
    boolean showingInspector() { return showInspector; }
    boolean choosingCopy() { return chooseCopy; }
    boolean choosingRedirect() { return chooseRedirect; }
    String deletingPageId() { return deletingPageId; }
    String inspectedPageId() { return inspectedPageId; }
    boolean formConflict() { return formConflict; }
    long selectionRevision() { return ClientMapEditorState.cartographyWorkspace().selectionDraft(); }

    void beginRedirect(String pageId) {
        deletingPageId = pageId; chooseRedirect = true; showPages = true; showInspector = false;
    }
    void startCopy() { chooseCopy = true; showPages = true; showInspector = false; }
    void showPages() { showPages = true; showInspector = false; }
    void hidePanels() { showPages = showInspector = false; }
    void showDrawingAndPages() { ClientMapEditorState.cartographyWorkspace().inspector(Inspector.DRAWING); showPages = showInspector = true; }
    void openCapturedRegion() { ClientMapEditorState.cartographyWorkspace().inspector(Inspector.REGIONS); }
    void resumeRegionCapture() {
        navigation.cancelGesture(); ClientMapEditorState.cartographyWorkspace().inspector(Inspector.REGIONS); navigation.resetScroll();
        elementInspector.clearLink(); chooseCopy = false; showPages = false; showInspector = true;
    }
    void pageCreationSubmitted(String pageId) { newPageId = pageId; creatingPage = false; }
    void selectCreatedPage() {
        if (newPageId != null && ClientMapEditorState.cartographyReady()
                && (ClientMapEditorState.cartographyWindowed() || ClientMapEditorState.cartography().page(newPageId) != null)) {
            ClientMapEditorState.cartographyPage(newPageId); newPageId = null;
        }
    }
    void handleMissingPage() {
        ClientMapEditorState.cartographyWorkspace().inspector(Inspector.PAGE); formHost.values().clear(); inspectedObject = null; formConflict = false;
    }
    void resetForConfigurationChange() { ClientMapEditorState.cartographyWorkspace().inspector(Inspector.DRAWING); elementInspector.clearLink(); formHost.values().clear(); }
    void acceptBaseline(Object baseline, long documentRevision) {
        inspectedObject = baseline; ClientMapEditorState.cartographyWorkspace().selectionDraft(documentRevision); formConflict = false;
    }
    void reopenInspectorDraft(long revision) { inspectedObject = inspectorObject(); openInspectorDraft(revision); }

    Object inspectorObject() {
        var page = this.page.get(); if (page == null) return null;
        return switch (inspector()) {
            case PAGE -> List.of(page.displayName(), page.width(), page.height());
            case PROJECTION -> page.projection();
            case REGIONS -> page.worldRegions().stream().filter(region -> region.id().equals(regionInspector.selectedRegionId())).findFirst();
            case LABEL -> tools.selection.element(page);
            case LINK -> elementInspector.authoritativeLink();
            case SETTINGS -> { var book = ClientMapEditorState.cartography(); yield List.of(book.basePageId(), book.automaticPageSelection(), book.fallback()); }
            case WORLD_BRUSH -> "world_brush";
            case DRAWING -> "drawing";
        };
    }
    CartographyEditorForms.FormKey formKey(Inspector section, String pageId) {
        String objectId = switch (section) {
            case LABEL -> tools.selection.id();
            case LINK -> elementInspector.selectedHotspot() == null ? null : elementInspector.selectedHotspot().id();
            case REGIONS -> regionInspector.selectedRegionId();
            default -> null;
        };
        return new CartographyEditorForms.FormKey(pageId, section.name(), objectId);
    }
    void openInspectorDraft(long revision) {
        if (inspector() == Inspector.PAGE || inspector() == Inspector.LABEL || inspector() == Inspector.LINK || inspector() == Inspector.REGIONS) {
            formHost.clearCurrent();
            formConflict = false;
            return;
        }
        var key = formKey(inspector(), inspectedPageId);
        formConflict = formHost.openCurrent(key, inspectedObject, revision);
    }
    String describeForm(CartographyEditorForms.FormKey key) {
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

    private boolean inspectedTargetMissing() {
        MapPage page = this.page.get();
        return switch (inspector()) {
            case LABEL -> tools.selection.id() != null && tools.selection.element(page) == null;
            case LINK -> elementInspector.replacingLink() && elementInspector.authoritativeLink() == null;
            case REGIONS -> regionInspector.missingSelectedRegion(page);
            default -> false;
        };
    }
    void initialize(long revision) {
        if (inspectedObject == null) { inspectedObject = inspectorObject(); inspectedPageId = page.get().id(); }
        inspectedPageId = page.get().id();
        openInspectorDraft(revision);
    }

    boolean observeSelection(long documentRevision) {
        var pin = selectedPin();
        boolean changed = !Objects.equals(observedObject, pin);
        observedObject = pin;
        if (awaiting(pin) || awaitingRegions()) return changed;

        if (changed && pin != null) reconcile(ClientMapEditorState.cartographyContentRevision(), documentRevision);
        if (!formConflict && Objects.equals(inspectedObject, inspectorObject())) ClientMapEditorState.cartographyWorkspace().selectionDraft(documentRevision);
        return changed;
    }

    private ClientEditorOverlays.Pinned selectedPin() {
        return switch (inspector()) {
            case LABEL -> tools.selection.labelPin(page.get());
            case LINK -> elementInspector.linkPin();
            case REGIONS -> regionInspector.selectedRegionPin(page.get());
            default -> null;
        };
    }

    private static boolean awaiting(ClientEditorOverlays.Pinned pin) {
        return pin != null && (pin.status() == ClientEditorOverlays.Status.LOADING || pin.status() == ClientEditorOverlays.Status.FAILED);
    }

    private boolean awaitingRegions() {
        if (inspector() != Inspector.REGIONS) return false;
        var selected = page.get();
        return selected == null || !ClientMapEditorState.cartographyRegionsReady(selected.id())
            || regionInspector.waitingForSelectedRegion(selected);
    }

    void reconcile(long revision, long documentRevision) {
        if (awaiting(selectedPin()) || awaitingRegions()) return;
        var current = inspectorObject();
        var key = formKey(inspector(), page.get() == null ? inspectedPageId : page.get().id());
        formHost.forms().observeServer(key, current, revision, inspectedTargetMissing());
        formConflict = formHost.forms().conflicted(key);
        if (!formConflict && !Objects.equals(inspectedObject, current)) {
            inspectedObject = current;
            ClientMapEditorState.cartographyWorkspace().selectionDraft(documentRevision);
        }
    }
    void returnToForm(CartographyEditorForms.FormKey key) {
        var definition = ClientMapEditorState.cartography();
        if (key.pageId() != null && definition != null && definition.page(key.pageId()) != null)
            ClientMapEditorState.cartographyPage(key.pageId());
        ClientMapEditorState.cartographyWorkspace().inspector(switch (key.section()) {
            case "PAGE_CREATE", "PAGE_RENAME", "PAGE_DIMENSIONS", "PAGE_WINDOW" -> Inspector.PAGE;
            case "PROJECTION_CENTER", "PROJECTION_CALIBRATION", "PROJECTION_COVERAGE", "PROJECTION_SCALE", "PROJECTION_MANUAL" -> Inspector.PROJECTION;
            case "LABEL", "LABEL_CREATE" -> Inspector.LABEL;
            case "LINK" -> Inspector.LINK;
            case "REGION", "REGION_CREATE" -> Inspector.REGIONS;
            case "PALETTE" -> Inspector.DRAWING;
            default -> Inspector.PAGE;
        });
        if (key.section().equals("PAGE_CREATE")) creatingPage = true;
        if (key.section().equals("REGION_CREATE")) regionInspector.resumeCreate(key.objectId());
        else if (key.section().equals("REGION")) regionInspector.selectRegion(key.objectId());
        if (key.section().equals("LABEL")) tools.selection.id(key.objectId(), ObjectKind.LABEL);
        showPages = false; showInspector = true;
    }
    void setInspector(Inspector next) {
        var view = ClientMapEditorState.view();
        if (view != null && ClientMapEditorState.cartographyReady()) navigation.documentRevision(view.draftRevision());
        if (next != Inspector.PAGE) chooseCopy = false;
        chooseRedirect = false;
        if (next != Inspector.PROJECTION) projectionInspector.cancelCapture();
        String pageId = page.get() == null ? "" : page.get().id();
        ClientMapEditorState.cartographyWorkspace().inspector(next); navigation.resetScroll();
        navigation.clearError(); ClientMapEditorState.cartographyWorkspace().selectionDraft(navigation.documentRevision());
        inspectedPageId = pageId;
        inspectedObject = inspectorObject();
        openInspectorDraft(ClientMapEditorState.cartographyContentRevision());
        showInspector = true; showPages = false; navigation.refresh();
    }

    void choosePage(String id) {
        if (chooseRedirect) {
            chooseRedirect = false; showPages = false; showInspector = true;
            navigation.confirmRedirect(deletingPageId, id);
        } else if (elementInspector.choosingDestination()) {
            elementInspector.chooseDestination(id); showPages = false; showInspector = true;
            inspectedObject = inspectorObject();
        } else if (chooseCopy) {
            chooseCopy = false; showPages = false; showInspector = true;
            if (!id.equals(page.get().id())) {
                var action = new MapEditorAction.CopyMapDrawing(page.get().id(), id);
                if (!ClientMapEditorState.cartographyHasDrawing(page.get().id())) navigation.commit(action);
                else navigation.confirm("screen.veiled.cartography.copy_drawing", action);
            }
        } else {
            navigation.cancelGesture(); projectionInspector.reset();
            ClientMapEditorState.cartographyPage(id); tools.selection.id(null); ClientMapEditorState.cartographyWorkspace().inspector(Inspector.PAGE);
            showPages = false; showInspector = true;
            inspectedPageId = id; inspectedObject = inspectorObject();
            openInspectorDraft(ClientMapEditorState.cartographyContentRevision());
            ClientMapEditorState.cartographyWorkspace().selectionDraft(navigation.documentRevision());
        }
        navigation.refresh();
    }

    void newPage() {
        setInspector(Inspector.PAGE);
        creatingPage = true;
        navigation.refresh();
    }
    private CartographyIssueTarget pendingFocus;

    void resumeFocus() {
        var target = pendingFocus;
        pendingFocus = null;
        if (target == null) return;
        if (target.pageId().equals(ClientMapEditorState.cartographyPage())) focusTarget(target);
        else setInspector(Inspector.SETTINGS);
    }

    void focusTarget(CartographyIssueTarget target) {
        if (target == null) { setInspector(Inspector.SETTINGS); return; }
        if (ClientMapEditorState.cartography().page(target.pageId()) == null) {
            if (ClientMapEditorState.cartographyWindowed()) {
                pendingFocus = target;
                ClientMapEditorState.cartographyPage(target.pageId());
            } else setInspector(Inspector.SETTINGS);
            return;
        }
        navigation.cancelGesture(); ClientMapEditorState.cartographyPage(target.pageId());
        switch (target.section()) {
            case "hotspots" -> tools.selection.id(target.objectId(), ObjectKind.HOTSPOT);
            case "drawing.elements" -> tools.selection.id(target.objectId(), ObjectKind.LABEL);
            default -> tools.selection.id(null);
        }
        regionInspector.selectRegion(target.section().equals("worldRegions") ? target.objectId() : null);
        switch (target.section()) {
            case "hotspots" -> {
                var hotspot = tools.selection.hotspot(page.get());
                if (hotspot != null) elementInspector.openLink(page.get(), hotspot, true); else setInspector(Inspector.PAGE);
            }
            case "drawing.elements" -> setInspector(tools.selection.element(page.get()) == null ? Inspector.PAGE : Inspector.LABEL);
            case "worldRegions" -> setInspector(Inspector.REGIONS);
            case "projection" -> setInspector(Inspector.PROJECTION);
            case "settings" -> setInspector(Inspector.SETTINGS);
            default -> setInspector(Inspector.PAGE);
        }
        navigation.syncTransform();
        var element = tools.selection.element(page.get()); var hotspot = tools.selection.hotspot(page.get());
        String regionId = regionInspector.selectedRegionId();
        var pinned = regionId == null ? null : ClientMapEditorState.pinCartographyObject(
            page.get().id(), ObjectKind.REGION, regionId);
        var region = pinned != null && pinned.value() instanceof MapWorldRegion found ? found : null;
        MapPoint center = hotspot != null ? MapPolygons.interiorPoint(hotspot.polygon()) : element instanceof MapElement.Label label ? label.position()
            : region != null ? page.get().projection().project((region.minX() + (double) region.maxX()) / 2, (region.minZ() + (double) region.maxZ()) / 2) : null;
        if (center != null) navigation.centerCanvas(center);
    }

}

final class CartographyInspectorNavigation implements CartographyInspectorController.Navigation {
    private final net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState workspace;
    private final CartographyInspectorWidgets widgets;
    private final CartographyGestureController gesture;
    private final java.util.function.Supplier<CartographyPageRemoval> pageRemoval;
    private final Runnable clearError, refresh, syncTransform;
    private final java.util.function.Consumer<MapPoint> center;
    private final java.util.function.Consumer<MapEditorAction> commit;
    private final java.util.function.BiConsumer<String, MapEditorAction> confirm;

    CartographyInspectorNavigation(net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState workspace, CartographyInspectorWidgets widgets,
            CartographyGestureController gesture, java.util.function.Supplier<CartographyPageRemoval> pageRemoval,
            Runnable clearError, Runnable refresh, Runnable syncTransform, java.util.function.Consumer<MapPoint> center,
            java.util.function.Consumer<MapEditorAction> commit, java.util.function.BiConsumer<String, MapEditorAction> confirm) {
        this.workspace = workspace; this.widgets = widgets; this.gesture = gesture; this.pageRemoval = pageRemoval;
        this.clearError = clearError; this.refresh = refresh; this.syncTransform = syncTransform;
        this.center = center; this.commit = commit; this.confirm = confirm;
    }
    public long documentRevision() { return workspace.formDraft(); }
    public void documentRevision(long revision) { workspace.formDraft(revision); }
    public void resetScroll() { widgets.resetScroll(); }
    public void clearError() { clearError.run(); }
    public void refresh() { refresh.run(); }
    public void cancelGesture() { gesture.cancel(); }
    public void syncTransform() { syncTransform.run(); }
    public void centerCanvas(MapPoint point) { center.accept(point); }
    public void confirmRedirect(String pageId, String destinationId) { pageRemoval.get().confirmRedirect(pageId, destinationId); }
    public void commit(MapEditorAction action) { commit.accept(action); }
    public void confirm(String key, MapEditorAction action) { confirm.accept(key, action); }
}
