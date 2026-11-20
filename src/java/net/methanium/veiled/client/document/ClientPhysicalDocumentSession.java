package net.methanium.veiled.client.document;

import java.time.Duration;
import java.util.UUID;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.payload.documents.PhysicalDocumentReadResultPayload;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class ClientPhysicalDocumentSession {
    private static final long REPLY_TIMEOUT_NANOS = Duration.ofSeconds(10).toNanos();
    private record Pending(ClientRoomSession.Token connection, UUID match, UUID request, UUID item, Screen origin, long opened) {}
    private static Pending pending;

    private ClientPhysicalDocumentSession() {}

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (pending != null && !current(client)) clear();
            if (pending != null && System.nanoTime() - pending.opened() >= REPLY_TIMEOUT_NANOS) rejected();
            if (client.gui.screen() instanceof PhysicalDocumentScreen screen && !screen.current()) screen.onClose();
        });
    }

    public static boolean opening(UUID request, UUID item, Screen origin) {
        var view = ClientGameState.view();
        if (view == null || item == null || !active(view.matchId())) return false;
        pending = new Pending(ClientRoomSession.token(), view.matchId(), request, item, origin, System.nanoTime());
        return true;
    }

    public static void cancelOpening(Screen origin) {
        if (pending != null && pending.origin() == origin) clear();
    }

    public static void clear() { pending = null; }

    static boolean active(UUID match) {
        var view = ClientGameState.view();
        var room = ClientRoomState.view();
        return view != null && view.matchId().equals(match) && view.result() == null && view.phase() != MatchPhase.GAME_END
            && !ClientAudienceState.observing()
            && (room == null || room.surface() == PlayerSurface.ACTIVE_PARTICIPANT && match.equals(room.matchId()));
    }

    private static boolean current(Minecraft client) {
        return pending.connection().equals(ClientRoomSession.token()) && client.gui.screen() == pending.origin()
            && active(pending.match());
    }

    public static void receive(Minecraft client, PhysicalDocumentReadResultPayload payload) {
        if (pending == null || !pending.request().equals(payload.requestId()) || !current(client)) return;
        if (System.nanoTime() - pending.opened() >= REPLY_TIMEOUT_NANOS
                || payload.result() instanceof PhysicalDocumentReadResultPayload.Rejection) {
            rejected();
            return;
        }
        var success = (PhysicalDocumentReadResultPayload.Success) payload.result();
        if (!pending.match().equals(success.matchId()) || !pending.item().equals(success.document().itemId())) return;
        var connection = pending.connection();
        clear();
        client.gui.setScreen(new PhysicalDocumentScreen(connection, success));
    }

    private static void rejected() {
        clear();
        ClientUiState.showInteractionFeedback(Component.translatable("document.veiled.read.unavailable"), 100);
    }
}
