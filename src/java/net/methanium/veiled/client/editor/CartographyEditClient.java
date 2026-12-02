package net.methanium.veiled.client.editor;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.*;

import java.util.UUID;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.model.MapElement;

/** Keeps submissions pending across tool changes and child screens. */
public final class CartographyEditClient {
    public record SubmissionTicket(UUID sessionId, UUID operationId, long baseRevision) {}
    public enum SubmissionStatus { PENDING, ACCEPTED, REJECTED }

    private static UUID session;
    private static long pendingRevision = -1;
    private static UUID operationId;
    private static long recoveryAt;
    private static MapElement preview;
    private static MapEditorAction.PaintMapPixels pixelPreview;
    private static final EditorOperationTracker operations = new EditorOperationTracker();

    private CartographyEditClient() {}

    public static boolean pending() {
        var view = ClientMapEditorState.view();
        boolean acceptedRevisionVisible = status(new SubmissionTicket(session, operationId, pendingRevision)) == SubmissionStatus.ACCEPTED;
        if (view == null || !view.sessionId().equals(session) || acceptedRevisionVisible) clearPreview();
        return pendingRevision >= 0;
    }

    public static MapElement preview() { return pending() ? preview : null; }
    public static MapEditorAction.PaintMapPixels pixelPreview() { return pending() ? pixelPreview : null; }

    public static void acknowledge(net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload ack) {
        var tracked = operations.acknowledge(ack);
        if (tracked != null && !ack.accepted() && ack.operationId().equals(operationId) && pendingRevision >= 0) {
            clearPreview();
            ClientMapEditorState.rejectCartographyEdit();
        }
    }

    private static void clearPreview() {
        pendingRevision = -1;
        preview = null;
        pixelPreview = null;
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
        return trackedSubmit(action) != null;
    }

    public static SubmissionTicket trackedSubmit(MapEditorAction action) {
        var view = ClientMapEditorState.view();
        if (view == null || view.saving() || pending()) return null;
        try {
            if (action instanceof MapEditorAction.PaintMapPixels paint)
                net.methanium.veiled.network.codec.cartography.PixelCodec.compress(paint.spans());
            else if (action instanceof MapEditorAction.PaintMapTerrain paint)
                net.methanium.veiled.network.codec.cartography.PixelCodec.compress(paint.coverage());
        } catch (RuntimeException failure) {
            net.methanium.veiled.client.hud.ClientUiState.showError("cartography", net.minecraft.network.chat.Component.translatable("screen.veiled.cartography.title"),
                net.minecraft.network.chat.Component.translatable("validation.veiled.cartography.gesture_size"), java.util.List.of());
            return null;
        }
        var id = UUID.randomUUID();
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
            new net.methanium.veiled.network.payload.cartography.MapEditorActionPayload(view.sessionId(), view.draftRevision(), id, action));
        // These operations do not change the draft synchronously.
        var ticket = new SubmissionTicket(view.sessionId(), id, view.draftRevision());
        remember(ticket);
        if (action instanceof MapEditorAction.Save || action instanceof MapEditorAction.SaveDraft || action instanceof MapEditorAction.StartWorldBrush
                || action instanceof MapEditorAction.ControlWorldBrush control && control.command() != MapEditorAction.ControlWorldBrush.Command.FINISH && control.command() != MapEditorAction.ControlWorldBrush.Command.CLOSE
                || action instanceof MapEditorAction.CaptureMapCorner corner && corner.first()) {
            session = view.sessionId(); operationId = id;
            return ticket;
        }
        track(view.sessionId(), view.draftRevision(), id, action, System.nanoTime());
        return ticket;
    }

    public static SubmissionStatus status(SubmissionTicket ticket) {
        if (ticket == null) return null;
        var status = operations.status(new EditorOperationTracker.Ticket(ticket.sessionId(), ticket.operationId(), ticket.baseRevision()),
            ClientMapEditorState.view(), view -> !view.cartography().configured() || ClientMapEditorState.cartographyReady());
        return status == null ? null : SubmissionStatus.valueOf(status.name());
    }

    private static void remember(SubmissionTicket ticket) {
        operations.track(ticket.sessionId(), ticket.operationId(), ticket.baseRevision());
    }

    static void track(UUID sessionId, long revision, UUID id, MapEditorAction action, long now) {
        session = sessionId; pendingRevision = revision; operationId = id;
        remember(new SubmissionTicket(sessionId, id, revision));
        recoveryAt = now + 20_000_000_000L;
        pixelPreview = action instanceof MapEditorAction.PaintMapPixels paint ? paint : null;
        preview = switch (action) {
            case MapEditorAction.AddMapElement value -> value.element();
            case MapEditorAction.ReplaceMapElement value -> value.element();
            default -> null;
        };
    }
}
