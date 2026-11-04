package net.methanium.veiled.client;

import java.util.UUID;
import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.map.cartography.MapElement;

/** Keeps submissions pending across tool changes and child screens. */
public final class CartographyEditClient {
    private static UUID session;
    private static long pendingRevision = -1;
    private static UUID operationId;
    private static long recoveryAt;
    private static MapElement preview;
    private static MapEditorAction.PaintMapPixels pixelPreview;
    private static long acknowledgedRevision = -1;

    private CartographyEditClient() {}

    public static boolean pending() {
        var view = ClientMapEditorState.view();
        if (view == null || !view.sessionId().equals(session)
                || acknowledgedRevision >= 0 && view.draftRevision() >= acknowledgedRevision
                    && (!view.cartography().configured() || ClientMapEditorState.cartographyReady())) {
            pendingRevision = -1; preview = null; pixelPreview = null;
        }
        return pendingRevision >= 0;
    }

    public static MapElement preview() { return pending() ? preview : null; }
    public static MapEditorAction.PaintMapPixels pixelPreview() { return pending() ? pixelPreview : null; }

    public static void acknowledge(net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload ack) {
        if (!ack.sessionId().equals(session) || !ack.operationId().equals(operationId)) return;
        if (!ack.accepted()) {
            pendingRevision = -1; preview = null; pixelPreview = null;
            ClientMapEditorState.rejectCartographyEdit();
        } else acknowledgedRevision = ack.acceptedRevision();
    }

    public static void tick() {
        if (!recoveryDue(System.nanoTime())) return;
        ClientMapEditorState.recoverCartography();
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
            new net.methanium.veiled.network.payload.cartography.CartographyEditorSnapshotRequestPayload(session, pendingRevision, operationId));
    }

    static boolean recoveryDue(long now) {
        if (!pending() || now < recoveryAt) return false;
        recoveryAt = now + 20_000_000_000L;
        return true;
    }

    public static boolean submit(MapEditorAction action) {
        var view = ClientMapEditorState.view();
        if (view == null || view.saving() || pending()) return false;
        if (action instanceof MapEditorAction.PaintMapPixels paint) {
            try { net.methanium.veiled.network.PixelCodec.compress(paint.spans()); }
            catch (RuntimeException failure) {
                net.methanium.veiled.client.hud.ClientUiState.showError("cartography", net.minecraft.network.chat.Component.translatable("screen.veiled.cartography.title"),
                    net.minecraft.network.chat.Component.translatable("validation.veiled.cartography.size"), java.util.List.of());
                return false;
            }
        }
        var id = UUID.randomUUID();
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
            new net.methanium.veiled.network.payload.cartography.MapEditorActionPayload(view.sessionId(), view.draftRevision(), id, action));
        // These operations do not change the draft synchronously.
        if (action instanceof MapEditorAction.Save || action instanceof MapEditorAction.SaveDraft || action instanceof MapEditorAction.StartWorldBrush
                || action instanceof MapEditorAction.ControlWorldBrush control && control.command() != MapEditorAction.ControlWorldBrush.Command.FINISH && control.command() != MapEditorAction.ControlWorldBrush.Command.CLOSE
                || action instanceof MapEditorAction.CaptureMapCorner corner && corner.first()) return true;
        track(view.sessionId(), view.draftRevision(), id, action, System.nanoTime());
        return true;
    }

    static void track(UUID sessionId, long revision, UUID id, MapEditorAction action, long now) {
        session = sessionId; pendingRevision = revision; operationId = id;
        recoveryAt = now + 20_000_000_000L;
        acknowledgedRevision = -1;
        pixelPreview = action instanceof MapEditorAction.PaintMapPixels paint ? paint : null;
        preview = switch (action) {
            case MapEditorAction.AddMapElement value -> value.element();
            case MapEditorAction.ReplaceMapElement value -> value.element();
            default -> null;
        };
    }
}
