package net.methanium.veiled.client;

import java.util.UUID;
import java.util.LinkedHashMap;
import java.util.Map;
import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.map.cartography.MapElement;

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
    private static long acknowledgedRevision = -1;
    private record TrackedSubmission(SubmissionTicket ticket, SubmissionStatus status, long acceptedRevision) {}
    private static final Map<UUID, TrackedSubmission> submissions = new LinkedHashMap<>();

    private CartographyEditClient() {}

    public static boolean pending() {
        var view = ClientMapEditorState.view();
        boolean acceptedRevisionVisible = view != null && view.sessionId().equals(session)
            && acknowledgedRevision >= 0 && view.draftRevision() >= acknowledgedRevision
            && (!view.cartography().configured() || ClientMapEditorState.cartographyReady());
        if (view == null || !view.sessionId().equals(session) || acceptedRevisionVisible) {
            if (acceptedRevisionVisible) {
                TrackedSubmission tracked = submissions.get(operationId);
                if (tracked != null && tracked.status() == SubmissionStatus.PENDING) {
                    submissions.put(operationId, new TrackedSubmission(
                        tracked.ticket(), SubmissionStatus.ACCEPTED, acknowledgedRevision));
                }
            }
            pendingRevision = -1; preview = null; pixelPreview = null;
        }
        return pendingRevision >= 0;
    }

    public static MapElement preview() { return pending() ? preview : null; }
    public static MapEditorAction.PaintMapPixels pixelPreview() { return pending() ? pixelPreview : null; }

    public static void acknowledge(net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload ack) {
        TrackedSubmission tracked = submissions.get(ack.operationId());
        if (tracked == null || !tracked.ticket().sessionId().equals(ack.sessionId())) return;
        if (!ack.accepted()) {
            submissions.put(ack.operationId(), new TrackedSubmission(tracked.ticket(), SubmissionStatus.REJECTED, -1));
            if (ack.operationId().equals(operationId) && pendingRevision >= 0) {
                pendingRevision = -1; preview = null; pixelPreview = null;
                ClientMapEditorState.rejectCartographyEdit();
            }
        } else {
            submissions.put(ack.operationId(), new TrackedSubmission(tracked.ticket(), SubmissionStatus.PENDING, ack.acceptedRevision()));
            if (ack.operationId().equals(operationId)) acknowledgedRevision = ack.acceptedRevision();
        }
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
        if (action instanceof MapEditorAction.PaintMapPixels paint) {
            try { net.methanium.veiled.network.PixelCodec.compress(paint.spans()); }
            catch (RuntimeException failure) {
                net.methanium.veiled.client.hud.ClientUiState.showError("cartography", net.minecraft.network.chat.Component.translatable("screen.veiled.cartography.title"),
                    net.minecraft.network.chat.Component.translatable("validation.veiled.cartography.size"), java.util.List.of());
                return null;
            }
        } else if (action instanceof MapEditorAction.PaintMapTerrain paint) {
            try { net.methanium.veiled.network.PixelCodec.compress(paint.coverage()); }
            catch (RuntimeException failure) {
                net.methanium.veiled.client.hud.ClientUiState.showError("cartography", net.minecraft.network.chat.Component.translatable("screen.veiled.cartography.title"),
                    net.minecraft.network.chat.Component.translatable("validation.veiled.cartography.size"), java.util.List.of());
                return null;
            }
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
            session = view.sessionId(); operationId = id; acknowledgedRevision = -1;
            return ticket;
        }
        track(view.sessionId(), view.draftRevision(), id, action, System.nanoTime());
        return ticket;
    }

    public static SubmissionStatus status(SubmissionTicket ticket) {
        if (ticket == null) return null;
        TrackedSubmission tracked = submissions.get(ticket.operationId());
        if (tracked == null || !tracked.ticket().equals(ticket)) return null;
        if (tracked.status() == SubmissionStatus.PENDING && tracked.acceptedRevision() >= 0) {
            var view = ClientMapEditorState.view();
            if (view != null && view.sessionId().equals(ticket.sessionId())
                    && view.draftRevision() >= tracked.acceptedRevision()
                    && (!view.cartography().configured() || ClientMapEditorState.cartographyReady())) {
                tracked = new TrackedSubmission(ticket, SubmissionStatus.ACCEPTED, tracked.acceptedRevision());
                submissions.put(ticket.operationId(), tracked);
            }
        }
        return tracked.status();
    }

    private static void remember(SubmissionTicket ticket) {
        submissions.put(ticket.operationId(), new TrackedSubmission(ticket, SubmissionStatus.PENDING, -1));
        while (submissions.size() > 64) submissions.remove(submissions.keySet().iterator().next());
    }

    static void track(UUID sessionId, long revision, UUID id, MapEditorAction action, long now) {
        session = sessionId; pendingRevision = revision; operationId = id;
        remember(new SubmissionTicket(sessionId, id, revision));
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
