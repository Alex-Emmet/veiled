package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.editor.cartography.ClientEditorCartography;
import net.methanium.veiled.client.editor.cartography.ClientEditorOverlays;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.Position;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries;
import net.methanium.veiled.client.editor.cartography.ExactCartographyRaster;
import net.methanium.veiled.client.editor.cartography.EditorCartographyPreview;
import net.methanium.veiled.client.screen.cartography.viewer.CartographyViewSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import java.util.function.BooleanSupplier;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import net.methanium.veiled.client.screen.cartography.support.CartographyLinksScreen;
import net.methanium.veiled.client.screen.cartography.workspace.MapCanvasEditorScreen;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages;

import java.util.UUID;
import net.methanium.veiled.client.editor.navigation.ClientPathSource;

import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.target.EditorTargetKind;

public final class ClientMapEditorState {
    private static final net.methanium.veiled.client.editor.validation.EditorValidationWorklist validation =
        new net.methanium.veiled.client.editor.validation.EditorValidationWorklist();
    public static net.methanium.veiled.client.editor.validation.EditorValidationWorklist validation() { return validation; }
    private static final net.methanium.veiled.client.editor.cartography.CartographyFocus cartographyFocus =
        new net.methanium.veiled.client.editor.cartography.CartographyFocus();
    public static net.methanium.veiled.client.editor.cartography.CartographyFocus cartographyFocus() { return cartographyFocus; }
    private static net.methanium.veiled.map.cartography.model.CartographyDefinition cartography;
    private static long cartographyRevision = -1;
    private static final net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState cartographyWorkspace = new net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState();
    public static net.methanium.veiled.client.editor.cartography.CartographyWorkspaceState cartographyWorkspace() { return cartographyWorkspace; }
    private static final ClientEditorCartography cartographyPages = new ClientEditorCartography();
    private static EditorCartographyPreview cartographyPreview;
    private static final ClientEditorOverlays cartographyOverlays = new ClientEditorOverlays();
    private static boolean overlayTurn = true;
    public enum CartographyStatus { UNAVAILABLE, LOADING, READY, FAILED }
    public static CartographyStatus cartographyStatus() {
        if (view == null || !view.cartography().configured()) return CartographyStatus.UNAVAILABLE;
        if (cartographyReady()) return cartographyPages.rasterFailed() ? CartographyStatus.FAILED : CartographyStatus.READY;
        return cartographyPages.failed() ? CartographyStatus.FAILED : CartographyStatus.LOADING;
    }
    public static void retryCartography() { cartographyPages.retry(); }
    public static void recoverCartography() {
        cartographyPages.clear();
        cartographyOverlays.clear();
    }
    public static EditorCartographyPagesCodec.Metadata cartographyMetadata() { return cartographyPages.metadata(); }
    public static boolean cartographyDiagnosticsFailed() { return cartographyPages.diagnosticsFailed(); }
    private static String capturedRegionId, capturedRegionPage;
    private static int capturedRegionPriority;
    private static String capturedRegionName = "";
    public static String capturedRegionName() { return capturedRegionName; }
    public static void capturedRegionName(String name) { capturedRegionName = name; }
    private static int cartographyRejections;
    public static int cartographyRejections() { return cartographyRejections; }
    public static void rejectCartographyEdit() {
        cartographyRejections++; pendingStroke = java.util.List.of(); capturedRegion(null, null, 0);
    }
    public static String capturedRegionId() { return capturedRegionId; }
    public static String capturedRegionPage() { return capturedRegionPage; }
    public static int capturedRegionPriority() { return capturedRegionPriority; }
    private static net.minecraft.core.BlockPos capturedRegionCorner;
    public static net.minecraft.core.BlockPos capturedRegionCorner() { return capturedRegionCorner; }
    public static void capturedRegionCorner(net.minecraft.core.BlockPos corner) { capturedRegionCorner = corner; }
    public static void capturedRegion(String id, String page, int priority) {
        capturedRegionId = id; capturedRegionPage = page; capturedRegionPriority = priority;
        if (id == null) { capturedRegionCorner = null; capturedRegionName = ""; }
    }
    private static java.util.List<net.methanium.veiled.map.cartography.model.MapPoint> pendingStroke = java.util.List.of();

    public static net.methanium.veiled.map.cartography.model.CartographyDefinition cartography() { return cartography; }
    public static long cartographyContentRevision() { return cartographyRevision; }

    public static boolean cartographyReady() {
        return view != null && view.cartography().configured() && cartography != null
            && cartographyRevision == view.cartography().revision() && cartographyPages.ready(cartographyWorkspace.page());
    }

    public static EditorCartographyPagesCodec.HeaderWindow cartographyHeaders(String search, int offset) {
        return cartographyPages.headers(search, offset);
    }

    public static boolean cartographyWindowed() { return cartographyPages.windowed(); }

    public static long cartographyHeaderGeneration() { return cartographyPages.headerGeneration(); }

    public static int cartographyPageCount() { return cartographyPages.totalPages(); }

    public static int cartographyPageOrdinal(String id) { return cartographyPages.pageOrdinal(id); }

    public static String cartographyPage() { return cartographyWorkspace.page(); }
    public static void cartographyPage(String id) {
        cartographyWorkspace.page(!cartographyPages.windowed() && cartography != null && cartography.page(id) == null
            ? cartography.basePageId() : id);
        pendingStroke = java.util.List.of();
    }
    public static java.util.List<net.methanium.veiled.map.cartography.model.MapPoint> pendingStroke() { return pendingStroke; }
    public static void pendingStroke(java.util.List<net.methanium.veiled.map.cartography.model.MapPoint> points) { pendingStroke = java.util.List.copyOf(points); }

    public static boolean cartographyRasterLoading() { return cartographyPages.rasterLoading(); }

    public static MapPage cartographySelectedPage() {
        var page = cartography == null ? null : cartography.page(cartographyWorkspace.page());
        return page == null ? null : cartographyOverlays.regionPage(page);
    }

    public static MapPage cartographyRegionPage(MapPage page) { return cartographyOverlays.regionPage(page); }

    public static int cartographyRegionCount(String page) { return cartographyPages.regionCount(page); }

    public static void requestCartographyRegions(String page, int offset) { cartographyOverlays.selectRegions(page, offset); }

    public static boolean cartographyRegionsReady(String page) { return cartographyOverlays.regionsReady(page); }

    public static boolean cartographyRegionsFailed(String page) { return cartographyOverlays.regionsFailed(page); }

    public static long cartographyRegionGeneration() { return cartographyOverlays.regionGeneration(); }

    public static EditorCartographyQueryCodec.PositionResult cartographyPosition(String page, double x, double y, double z,
            MapWorldRegion replacement) {
        return cartographyOverlays.position(page, new Position(x, y, z, replacement), true);
    }

    public static EditorCartographyQueryCodec.PositionResult cartographyPresence(String page, double x, double y, double z) {
        return cartographyOverlays.position(page, new Position(x, y, z, null), false);
    }

    public static void resolveCartographyPosition(String page, double x, double y, double z, Screen owner,
            java.util.function.Consumer<EditorCartographyQueryCodec.PositionResult> completed) {
        var expected = view;
        if (!cartographyReady()) return;
        cartographyOverlays.openPosition(page, new Position(x, y, z, null), () -> view != null
            && view.sessionId().equals(expected.sessionId()) && view.draftRevision() == expected.draftRevision()
            && Minecraft.getInstance().gui.screen() == owner, (position, failure) -> {
                if (failure == null) {
                cartographyPages.rememberHeader(position.resolvedHeader());
                completed.accept(position);
            }
            });
    }

    public static MapPage cartographyOverlayPage(MapPage page) { return cartographyOverlays.projected(page); }

    public static boolean cartographyOverlaysReady(String page) { return cartographyOverlays.ready(page); }

    public static ClientEditorOverlays.Pinned pinCartographyObject(String page, EditorCartographyQueries.ObjectKind kind, String id) {
        return cartographyOverlays.pin(page, kind, id);
    }

    public static net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.CategoryPage cartographyCategories(
            String page, int offset) {
        return cartographyOverlays.categories(page, offset);
    }

    public static boolean cartographyCategoriesFailed() { return cartographyOverlays.categoriesFailed(); }

    public static long cartographyCategoryGeneration() { return cartographyOverlays.categoryGeneration(); }

    public static EditorCartographyQueryCodec.LinkGraph cartographyGraph(String pageId) {
        return cartography == null ? null : cartographyOverlays.graph(pageId, cartography);
    }

    public static EditorCartographyQueryCodec.LinkPage cartographyLinks(String pageId, String search, int offset, int limit) {
        return cartographyOverlays.links(pageId, search, offset, limit);
    }

    public static long cartographyLinkGeneration() { return cartographyOverlays.linkGeneration(); }
    public static boolean cartographyLinksFailed() { return cartographyOverlays.linksFailed(); }

    public static int cartographyOutgoingLinks(String page) { return cartographyPages.outgoingLinks(page); }

    public static net.methanium.veiled.map.cartography.model.CartographyPages.ConnectionWindow cartographyConnections(
            String page, int offset, int limit) {
        return cartographyOverlays.connections(page, offset, limit);
    }

    public static PixelTile cartographyTile(String page, RasterPageAddress address) {
        return cartographyPages.tile(page, address);
    }

    public static boolean cartographyHasDrawing(String page) { return cartographyPages.hasDrawing(page); }

    public static void sampleCartography(String page, int x, int y, IntConsumer completed) {
        if (!cartographyReady()) return;
        var requested = view;
        var screen = net.minecraft.client.Minecraft.getInstance().gui.screen();
        cartographyPages.sample(page, x, y, color -> {
            if (view != null && view.sessionId().equals(requested.sessionId())
                    && view.cartography().revision() == requested.cartography().revision()
                    && page.equals(cartographyWorkspace.page())
                    && net.minecraft.client.Minecraft.getInstance().gui.screen() == screen) completed.accept(color);
        });
    }

    public static void readCartographyInbound(String page, BooleanSupplier current,
            BiConsumer<java.util.List<EditorCartographyQueryCodec.InboundLink>, Throwable> completed) {
        cartographyOverlays.inbound(page, current, completed);
    }

    public static void readExactCartographyGeometry(String page, BooleanSupplier current,
            BiConsumer<net.methanium.veiled.map.cartography.model.CartographyDefinition, Throwable> completed) {
        readCartographyInbound(page, current, (rows, failure) -> {
            if (failure != null) completed.accept(null, failure);
            else cartographyPages.exactGeometry(page, current, rows, completed);
        });
    }

    public static void readExactCartographyRaster(String page, BooleanSupplier current,
            BiConsumer<ExactCartographyRaster, Throwable> completed) {
        cartographyPages.exactRaster(page, current, completed);
    }

    public static void pauseCartographyRaster() {
        cartographyOverlays.closePosition();
        cartographyOverlays.cancelInbound();
        cartographyPages.cancelGeometry();
        cartographyPages.pauseRaster();
        cartographyOverlays.update(null);
    }

    public static void openCartographyPreview(String page, CartographyViewSource.WorldPosition position, Screen back) {
        if (!cartographyReady()) return;
        cartographyPreview = new EditorCartographyPreview(view, cartographyPages.previewBook(cartography, page), page, position, back);
        Minecraft.getInstance().gui.setScreen(cartographyPreview.screen());
    }

    public static void closeCartographyPreview(EditorCartographyPreview preview) {
        if (cartographyPreview != preview) return;
        cartographyPreview = null;
        cartographyOverlays.closeConnections();
        pauseCartographyRaster();
    }

    public static void tickCartography() {
        CartographyEditClient.tick();
        var screen = Minecraft.getInstance().gui.screen();
        var preview = cartographyPreview;
        if (preview != null && (screen != preview.screen() || !preview.available())) {
            closeCartographyPreview(preview);
            preview = null;
        }
        if (view == null || !view.cartography().configured()
                || !(screen instanceof MapCanvasEditorScreen || screen instanceof CartographyLinksScreen || preview != null)) return;
        var editor = screen instanceof MapCanvasEditorScreen canvas ? canvas : null;
        var demand = editor == null ? (preview == null ? null : preview.demand()) : editor.cartographyRasterDemand();
        cartographyOverlays.update(demand);
        if (cartographyReady() && cartographyOverlays.wantsQuery() && (cartographyOverlays.pending()
                || overlayTurn && cartographyPages.permitsOverlayRead())) {
            overlayTurn = false;
            cartographyOverlays.tick(view.sessionId(), view.cartography().revision());
            return;
        }
        overlayTurn = true;
        cartographyPages.tick(view.sessionId(), view.cartography().revision(), cartographyWorkspace.page(), demand, book -> {
            cartography = book;
            cartographyRevision = view.cartography().revision();
            if (book.page(cartographyWorkspace.page()) == null) cartographyWorkspace.page(book.basePageId());
        });
    }

    public static void receiveCartographyPage(EditorCartographyPages.Reply reply) {
        if (view != null && view.sessionId().equals(reply.request().session())
                && view.cartography().revision() == reply.request().revision()) cartographyPages.receive(reply);
    }

    public static void receiveCartographyQuery(EditorCartographyQueries.Reply reply) {
        if (view != null && view.sessionId().equals(reply.request().session())
                && view.cartography().revision() == reply.request().revision()) cartographyOverlays.receive(reply);
    }

    private static void clearCartography() {
        cartographyFocus.clear();
        cartographyPreview = null;
        cartography = null;
        cartographyRevision = -1;
        cartographyWorkspace.clear();
        cartographyPages.clear();
        cartographyOverlays.clear();
        pendingStroke = java.util.List.of();
        capturedRegion(null, null, 0);
    }
    private static MapEditorView view;
    private static EditorSaveProgress saveProgress;
    private static final EditorSaveActionBar saveActionBar = new EditorSaveActionBar();

    public static EditorSaveProgress saveProgress() { return saveProgress; }

    public static void acceptSaveProgress(UUID sessionId, EditorSaveProgress incoming) {
        if (view == null || !view.sessionId().equals(sessionId)) return;
        if (saveProgress == null || incoming.sequence() > saveProgress.sequence()) {
            saveProgress = incoming;
            saveActionBar.accept(incoming);
        }
    }

    public static Component nextSaveActionBarText() {
        return EditorSavePresentation.text(saveActionBar.nextVisible());
    }

    private static EditorTarget selectedTarget;
    private record IssueSelection(String code, String path, EditorTarget target,
            net.methanium.veiled.map.cartography.editing.CartographyIssueTarget cartography,
            net.methanium.veiled.map.validation.PathIssueSubject pathSubject,
            net.methanium.veiled.map.validation.IssueLocation location, long positionalGeneration) {}
    private static IssueSelection focusedIssue;

    public static void focusIssue(net.methanium.veiled.network.view.cartography.MapEditorIssueView issue) {
        focusedIssue = view != null && view.issues().contains(issue)
            ? new IssueSelection(issue.code(), issue.path(), issue.target(), issue.cartography(),
                issue.pathSubject(), issue.target() == null && issue.cartography() == null && issue.pathSubject() == null
                    ? issue.location() : null, view.evidence().positionalGeneration()) : null;
    }

    public static net.methanium.veiled.map.validation.IssueLocation issueLocation() {
        if (view == null || focusedIssue == null) return null;
        if (focusedIssue.pathSubject() != null) {
            var paths = ClientPathSource.source(view);
            if (paths == null || !focusedIssue.pathSubject().exists(paths)) return null;
        }
        var target = focusedIssue.target();
        if (target != null && (target.kind() == EditorTargetKind.HOUSE || target.kind() == EditorTargetKind.SEAT
                || target.kind() == EditorTargetKind.EXECUTION) && (focusedIssue.positionalGeneration() < 0 || view.evidence().positionalGeneration() != focusedIssue.positionalGeneration())) return null;
        var matches = view.issues().stream().filter(issue -> issue.code().equals(focusedIssue.code())
            && issue.path().equals(focusedIssue.path()) && java.util.Objects.equals(issue.target(), target)
            && java.util.Objects.equals(issue.cartography(), focusedIssue.cartography())
            && java.util.Objects.equals(issue.pathSubject(), focusedIssue.pathSubject())
            // Only the position tells issues apart that belong to nothing else.
            && (focusedIssue.location() == null || focusedIssue.location().equals(issue.location()))).toList();
        return matches.size() == 1 ? matches.getFirst().location() : null;
    }
    private static net.methanium.veiled.client.screen.cartography.editor.MapEditorScreen panel;
    private static net.methanium.veiled.client.screen.cartography.workspace.MapCanvasEditorScreen cartographyPanel;

    public static net.methanium.veiled.client.screen.cartography.workspace.MapCanvasEditorScreen cartographyPanel(net.minecraft.client.gui.screens.Screen back) {
        if (cartographyPanel == null) cartographyPanel = new net.methanium.veiled.client.screen.cartography.workspace.MapCanvasEditorScreen(back);
        cartographyPanel.returnTo(back);
        if (capturedRegionId != null) cartographyPanel.resumeRegionCapture();
        return cartographyPanel;
    }
    private static void discardCartographyPanel() {
        var previous = cartographyPanel;
        cartographyPanel = null;
        if (previous == null) return;
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.isSameThread()) previous.dispose();
        else minecraft.execute(previous::dispose);
    }

    public static net.methanium.veiled.client.screen.cartography.editor.MapEditorScreen panel() {
        if (panel == null) panel = new net.methanium.veiled.client.screen.cartography.editor.MapEditorScreen();
        return panel;
    }
    public static boolean hasPendingMapEditorFields() { return panel != null && panel.hasPendingLocalChanges(); }
    public static boolean hasMapEditorFieldConflicts() { return panel != null && panel.hasLocalConflicts(); }
    private static final java.util.Set<String> hiddenOverlays = new java.util.HashSet<>(java.util.Set.of("order", "pairing"));

    public static boolean overlay(String name) { return !hiddenOverlays.contains(name); }

    public static void overlay(String name, boolean enabled) {
        if (enabled) hiddenOverlays.remove(name);
        else hiddenOverlays.add(name);
    }

    private ClientMapEditorState() {}

    public static MapEditorView view() {
        return view;
    }

    public static EditorTarget selectedTarget() { return selectedTarget; }
    public static void select(EditorTarget target) { selectedTarget = target; }
    public static void acceptIssuePage(net.methanium.veiled.network.payload.cartography.MapEditorIssuePagePayload payload) {
        MapEditorView incoming = payload.view();
        if (!validation.query().equals(payload.query()) || !validation.severityId().equals(payload.severity()) || !validation.categoryId().equals(payload.category())
                || !validation.translatedCodes().equals(payload.translatedCodes()) || validation.requestedOffset() != incoming.evidence().offset()) return;
        if (view == null || !view.sessionId().equals(incoming.sessionId()) || view.viewRevision() != incoming.viewRevision()
                || !view.evidence().reportId().equals(incoming.evidence().reportId())
                || !view.pathSource().equals(incoming.pathSource())) return;
        view = incoming;
    }

    public static void update(MapEditorView incoming) {
        boolean newSession = view == null || !view.sessionId().equals(incoming.sessionId());
        if (!newSession && (incoming.viewRevision() < view.viewRevision()
                || incoming.pathSource().revision() < view.pathSource().revision()
                || incoming.pathSource().repositoryRevision() < view.pathSource().repositoryRevision()
                || incoming.pathSource().revision() == view.pathSource().revision()
                    && incoming.pathSource().repositoryRevision() == view.pathSource().repositoryRevision()
                    && !incoming.pathSource().sameSource(view.pathSource()))) return;
        if (newSession) {
            clearCartography();
            validation.clear();
            saveProgress = null;
            saveActionBar.clear();
        } else if (incoming.cartography().revision() != view.cartography().revision()) {
            pendingStroke = java.util.List.of();
            cartographyPages.clear();
            cartographyOverlays.clear();
        }
        if (!incoming.cartography().configured()) clearCartography();
        view = incoming;
        net.methanium.veiled.client.editor.navigation.PathEditorTool.install(incoming);
        ClientPathSource.install(incoming);
        if (incoming.saveProgress() != null) acceptSaveProgress(incoming.sessionId(), incoming.saveProgress());
        cartographyWorkspace.accept(incoming);
        if (!validation.query().isEmpty() || validation.severity() != null || validation.category() != null) validation.requestPage(incoming, 0);
        if (newSession) {
            resetSelection();
            return;
        }
        if (selectedTarget != null && !exists(incoming, selectedTarget)) {
            selectedTarget = null;
        }
    }

    private static boolean exists(MapEditorView view, EditorTarget target) {
        return switch (target.kind()) {
            case DAY_SPAWN, MEETING_AREA -> true;
            case HOUSE, SEAT -> target.index() < view.slots().size();
            case EXECUTION -> target.index() < view.executionPositions().size();
        };
    }

    public static void close(UUID sessionId) {
        if (view != null && view.sessionId().equals(sessionId)) {
            saveActionBar.detach();
            resetAttachment();
        }
    }

    private static void resetAttachment() {
        clearCartography();
        view = null;
        saveProgress = null;
        validation.clear();
        resetSelection();
        ClientPathSource.install(null);
        net.methanium.veiled.client.editor.navigation.PathEditorTool.install(null);
    }

    private static void resetSelection() {
        focusedIssue = null;
        panel = null;
        discardCartographyPanel();
        selectedTarget = null;
    }

    public static void clear() {
        saveActionBar.clear();
        resetAttachment();
        hiddenOverlays.clear();
        hiddenOverlays.addAll(java.util.Set.of("order", "pairing"));
    }
}
