package net.methanium.veiled.client;

import java.util.UUID;

import net.methanium.veiled.network.view.MapEditorView;
import net.methanium.veiled.map.EditorTarget;
import net.methanium.veiled.map.EditorTargetKind;

public final class ClientMapEditorState {
    private static net.methanium.veiled.map.cartography.CartographyDefinition cartography;
    private static long cartographyRevision = -1;
    private static String cartographyPage;
    private static net.methanium.veiled.network.payload.cartography.CartographyEditorSnapshotPayload cartographySnapshot;
    private static net.methanium.veiled.network.CartographyFragmentAssembler cartographyTransfer;
    private static net.methanium.veiled.network.CartographyFragmentAssembler cartographyDecoding;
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
    private static java.util.List<net.methanium.veiled.map.cartography.MapPoint> pendingStroke = java.util.List.of();

    public static net.methanium.veiled.map.cartography.CartographyDefinition cartography() { return cartography; }
    public static boolean cartographyReady() { return view != null && view.cartography().configured() && cartography != null && cartographyRevision == view.cartography().revision(); }
    public static String cartographyPage() { return cartographyPage; }
    public static void cartographyPage(String id) {
        cartographyPage = cartography != null && cartography.page(id) == null ? cartography.basePageId() : id;
        pendingStroke = java.util.List.of();
    }
    public static java.util.List<net.methanium.veiled.map.cartography.MapPoint> pendingStroke() { return pendingStroke; }
    public static void pendingStroke(java.util.List<net.methanium.veiled.map.cartography.MapPoint> points) { pendingStroke = java.util.List.copyOf(points); }

    public static void tickCartography() {
        CartographyEditClient.tick();
        var client = net.minecraft.client.Minecraft.getInstance();
        if (view == null || !view.cartography().configured() || !net.methanium.veiled.client.screen.MapCanvasEditorScreen.isCartographyEditor(client.gui.screen())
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
        cartographyTransfer = new net.methanium.veiled.network.CartographyFragmentAssembler(snapshot.hash(), snapshot.length(), snapshot.fragments());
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
                if (book.page(cartographyPage) == null) cartographyPage = book.basePageId();
            });
        } catch (RuntimeException failure) { cartographyTransfer = null; cartographyRequestAt = 0; }
    }

    public static void cartographyDelta(net.methanium.veiled.network.payload.cartography.CartographyEditorDeltaPayload delta) {
        if (view == null || !view.sessionId().equals(delta.sessionId()) || delta.revision() <= cartographyRevision) return;
        if (cartography == null || cartographyRevision != delta.previousRevision() || delta.revision() != delta.previousRevision() + 1) {
            retryCartography(); return;
        }
        try {
            var change = net.methanium.veiled.network.CartographyDeltaCodec.decode(delta.bytes());
            cartography = change.apply(cartography); cartographyRevision = delta.revision();
            cartographySnapshot = null; cartographyTransfer = null; cartographyDecoding = null; cartographyStatus = CartographyStatus.READY;
            if (cartography.page(cartographyPage) == null) cartographyPage = cartography.basePageId();
        } catch (RuntimeException failure) { retryCartography(); }
    }

    private static void clearCartography() {
        cartography = null; cartographyRevision = -1; cartographyPage = null; cartographySnapshot = null;
        cartographyTransfer = null; cartographyDecoding = null; pendingStroke = java.util.List.of(); requestedRevision = -1; cartographyRetries = 0;
        cartographyStatus = CartographyStatus.UNAVAILABLE;
        capturedRegion(null, null, 0);
    }
    private static MapEditorView view;
    private static EditorTarget selectedTarget;
    private static boolean pointing;
    private static net.methanium.veiled.network.view.MapEditorIssueView focusedIssue;

    public static void focusIssue(net.methanium.veiled.network.view.MapEditorIssueView issue) {
        focusedIssue = view != null && view.issues().contains(issue) ? issue : null;
    }

    public static net.methanium.veiled.map.validation.IssueLocation issueLocation() {
        return view != null && focusedIssue != null && view.issues().contains(focusedIssue) ? focusedIssue.location() : null;
    }
    private static net.methanium.veiled.client.screen.MapEditorScreen panel;
    private static net.methanium.veiled.client.screen.MapCanvasEditorScreen cartographyPanel;

    public static net.methanium.veiled.client.screen.MapCanvasEditorScreen cartographyPanel(net.minecraft.client.gui.screens.Screen back) {
        if (cartographyPanel == null) cartographyPanel = new net.methanium.veiled.client.screen.MapCanvasEditorScreen(back);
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

    public static net.methanium.veiled.client.screen.MapEditorScreen panel() {
        if (panel == null) panel = new net.methanium.veiled.client.screen.MapEditorScreen();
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
    public static boolean pointing() { return pointing; }
    public static void togglePointing() { pointing = view != null && selectedTarget != null && !pointing; }
    public static void setPointing(boolean value) { pointing = value && view != null && selectedTarget != null; }

    public static void update(MapEditorView incoming) {
        boolean newSession = view == null || !view.sessionId().equals(incoming.sessionId());
        if (!newSession && incoming.viewRevision() < view.viewRevision()) return;
        if (newSession) clearCartography();
        else if (incoming.cartography().revision() != view.cartography().revision()) {
            pendingStroke = java.util.List.of(); cartographySnapshot = null; cartographyTransfer = null;
        }
        if (!incoming.cartography().configured()) clearCartography();
        view = incoming;
        if (incoming.cartography().configured() && !cartographyReady()
                && (cartographyStatus != CartographyStatus.FAILED || requestedRevision != incoming.cartography().revision()))
            cartographyStatus = CartographyStatus.LOADING;
        if (newSession || focusedIssue != null && !incoming.issues().contains(focusedIssue)) focusedIssue = null;
        if (newSession) {
            panel = null;
            discardCartographyPanel();
            selectedTarget = null;
            pointing = false;
            return;
        }
        if (selectedTarget != null && !exists(incoming, selectedTarget)) {
            selectedTarget = null;
            pointing = false;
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
            view = null;
            clearCartography();
            focusedIssue = null;
            panel = null;
            discardCartographyPanel();
            selectedTarget = null;
            pointing = false;
        }
    }

    public static void clear() {
        clearCartography();
        view = null;
        focusedIssue = null;
        panel = null;
        discardCartographyPanel();
        selectedTarget = null;
        pointing = false;
        hiddenOverlays.clear();
        hiddenOverlays.addAll(java.util.Set.of("order", "pairing"));
    }
}
