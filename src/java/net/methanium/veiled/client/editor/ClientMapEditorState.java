package net.methanium.veiled.client.editor;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.cartography.*;

import net.methanium.veiled.client.*;

import java.util.UUID;
import net.methanium.veiled.client.editor.navigation.ClientPathSource;

import net.methanium.veiled.network.view.cartography.MapEditorView;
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
    private static net.methanium.veiled.network.payload.cartography.CartographyEditorSnapshotPayload cartographySnapshot;
    private static net.methanium.veiled.network.codec.cartography.CartographyFragmentAssembler cartographyTransfer;
    private static net.methanium.veiled.network.codec.cartography.CartographyFragmentAssembler cartographyDecoding;
    private static long cartographyRequestAt;
    private static int cartographyRetries;
    private static long requestedRevision = -1;
    public enum CartographyStatus { UNAVAILABLE, LOADING, READY, FAILED }
    private static CartographyStatus cartographyStatus = CartographyStatus.UNAVAILABLE;
    public static CartographyStatus cartographyStatus() { return cartographyReady() ? CartographyStatus.READY : cartographyStatus; }
    public static void retryCartography() {
        cartographyRetries = 0; cartographyRequestAt = 0; cartographySnapshot = null; cartographyTransfer = null; cartographyDecoding = null;
        cartographyStatus = CartographyStatus.LOADING;
    }
    public static void recoverCartography() {
        cartographyRevision = -1;
        retryCartography();
    }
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
    public static boolean cartographyReady() { return view != null && view.cartography().configured() && cartography != null && cartographyRevision == view.cartography().revision(); }
    public static String cartographyPage() { return cartographyWorkspace.page(); }
    public static void cartographyPage(String id) {
        cartographyWorkspace.page(cartography != null && cartography.page(id) == null ? cartography.basePageId() : id);
        pendingStroke = java.util.List.of();
    }
    public static java.util.List<net.methanium.veiled.map.cartography.model.MapPoint> pendingStroke() { return pendingStroke; }
    public static void pendingStroke(java.util.List<net.methanium.veiled.map.cartography.model.MapPoint> points) { pendingStroke = java.util.List.copyOf(points); }

    public static void tickCartography() {
        CartographyEditClient.tick();
        var client = net.minecraft.client.Minecraft.getInstance();
        if (view == null || !view.cartography().configured() || !net.methanium.veiled.client.screen.cartography.workspace.MapCanvasEditorScreen.isCartographyEditor(client.gui.screen())
                || cartographyReady()) return;
        if (requestedRevision != view.cartography().revision()) { retryCartography(); requestedRevision = view.cartography().revision(); }
        if (cartographyDecoding != null) return;
        long now = System.nanoTime();
        if (now < cartographyRequestAt) return;
        if (cartographyRetries >= 3) { cartographyStatus = CartographyStatus.FAILED; return; }
        cartographyRetries++;
        cartographyRequestAt = now + 20_000_000_000L;
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
            new net.methanium.veiled.network.payload.cartography.CartographyEditorSnapshotRequestPayload(view.sessionId(), view.cartography().revision()));
    }

    public static void cartographySnapshot(net.methanium.veiled.network.payload.cartography.CartographyEditorSnapshotPayload snapshot) {
        if (view == null || !snapshot.sessionId().equals(view.sessionId()) || snapshot.revision() != view.cartography().revision()) return;
        cartographySnapshot = snapshot; cartographyDecoding = null;
        cartographyTransfer = new net.methanium.veiled.network.codec.cartography.CartographyFragmentAssembler(snapshot.hash(), snapshot.length(), snapshot.fragments());
    }

    public static void cartographyFragment(net.methanium.veiled.network.payload.cartography.CartographyEditorFragmentPayload fragment) {
        if (view == null || cartographySnapshot == null || cartographyTransfer == null || !fragment.sessionId().equals(view.sessionId())
                || fragment.revision() != view.cartography().revision() || fragment.revision() != cartographySnapshot.revision()
                || !fragment.hash().equals(cartographySnapshot.hash())) return;
        try {
            if (!cartographyTransfer.accept(fragment.index(), fragment.bytes())) return;
            var completed = cartographyTransfer; cartographyTransfer = null; cartographyDecoding = completed;
            var snapshot = cartographySnapshot;
            ClientCartographyNetworking.decodeCompleted(completed, (book, failure) -> {
                if (view == null || cartographySnapshot != snapshot || cartographyDecoding != completed || !snapshot.sessionId().equals(view.sessionId())
                        || snapshot.revision() != view.cartography().revision()) return;
                cartographyDecoding = null;
                if (failure != null) { cartographyRequestAt = 0; return; }
                cartography = book; cartographyRevision = snapshot.revision();
                cartographyStatus = CartographyStatus.READY;
                if (book.page(cartographyWorkspace.page()) == null) cartographyWorkspace.page(book.basePageId());
            });
        } catch (RuntimeException failure) { cartographyTransfer = null; cartographyRequestAt = 0; }
    }

    public static void cartographyDelta(net.methanium.veiled.network.payload.cartography.CartographyEditorDeltaPayload delta) {
        if (view == null || !view.sessionId().equals(delta.sessionId()) || delta.revision() <= cartographyRevision) return;
        if (cartography == null || cartographyRevision != delta.previousRevision() || delta.revision() != delta.previousRevision() + 1) {
            retryCartography(); return;
        }
        try {
            var change = net.methanium.veiled.network.codec.cartography.CartographyDeltaCodec.decode(delta.bytes());
            cartography = change.apply(cartography); cartographyRevision = delta.revision();
            cartographySnapshot = null; cartographyTransfer = null; cartographyDecoding = null; cartographyStatus = CartographyStatus.READY;
            if (cartography.page(cartographyWorkspace.page()) == null) cartographyWorkspace.page(cartography.basePageId());
        } catch (RuntimeException failure) { retryCartography(); }
    }

    private static void clearCartography() {
        cartographyFocus.clear();
        cartography = null; cartographyRevision = -1; cartographyWorkspace.clear(); cartographySnapshot = null;
        cartographyTransfer = null; cartographyDecoding = null; pendingStroke = java.util.List.of(); requestedRevision = -1; cartographyRetries = 0;
        cartographyStatus = CartographyStatus.UNAVAILABLE;
        capturedRegion(null, null, 0);
    }
    private static MapEditorView view;
    private static net.methanium.veiled.map.authoring.progress.EditorSaveProgress saveProgress;
    public static net.methanium.veiled.map.authoring.progress.EditorSaveProgress saveProgress() { return saveProgress; }
    public static void acceptSaveProgress(UUID sessionId, net.methanium.veiled.map.authoring.progress.EditorSaveProgress incoming) {
        if (view == null || !view.sessionId().equals(sessionId)) return;
        if (saveProgress == null || incoming.sequence() > saveProgress.sequence()) saveProgress = incoming;
    }
    private static EditorTarget selectedTarget;
    private record IssueSelection(String code, String path, EditorTarget target,
            net.methanium.veiled.map.cartography.editing.CartographyIssueTarget cartography,
            net.methanium.veiled.map.validation.PathIssueSubject pathSubject, long positionalGeneration) {}
    private static IssueSelection focusedIssue;

    public static void focusIssue(net.methanium.veiled.network.view.cartography.MapEditorIssueView issue) {
        focusedIssue = view != null && view.issues().contains(issue)
            ? new IssueSelection(issue.code(), issue.path(), issue.target(), issue.cartography(),
                issue.pathSubject(), view.evidence().positionalGeneration()) : null;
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
            && java.util.Objects.equals(issue.pathSubject(), focusedIssue.pathSubject())).toList();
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
    public static void togglePathTool() {
        net.methanium.veiled.client.editor.navigation.PathEditorTool.setEnabled(
            !net.methanium.veiled.client.editor.navigation.PathEditorTool.enabled());
    }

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
                || incoming.pathSource().revision() == view.pathSource().revision() && !incoming.pathSource().equals(view.pathSource()))) return;
        if (newSession) { clearCartography(); validation.clear(); saveProgress = null; }
        else if (incoming.cartography().revision() != view.cartography().revision()) {
            pendingStroke = java.util.List.of(); cartographySnapshot = null; cartographyTransfer = null;
        }
        if (!incoming.cartography().configured()) clearCartography();
        view = incoming;
        net.methanium.veiled.client.editor.navigation.PathEditorTool.install(incoming);
        ClientPathSource.install(incoming);
        if (incoming.saveProgress() != null) acceptSaveProgress(incoming.sessionId(), incoming.saveProgress());
        cartographyWorkspace.accept(incoming);
        if (!validation.query().isEmpty() || validation.severity() != null || validation.category() != null) validation.requestPage(incoming, 0);
        if (incoming.cartography().configured() && !cartographyReady()
                && (cartographyStatus != CartographyStatus.FAILED || requestedRevision != incoming.cartography().revision()))
            cartographyStatus = CartographyStatus.LOADING;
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
        if (view != null && view.sessionId().equals(sessionId)) resetAttachment();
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
        resetAttachment();
        hiddenOverlays.clear();
        hiddenOverlays.addAll(java.util.Set.of("order", "pairing"));
    }
}
