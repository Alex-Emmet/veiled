package net.methanium.veiled.client.session;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.*;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.network.payload.match.PlayerPresenceSnapshotPayload;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPresence;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.methanium.veiled.world.spatial.ObserverPortalCollisionPolicy;
import net.methanium.veiled.audience.ObserverMode;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

public final class ClientAudienceState {
    private static UUID match;
    private static UUID observerSessionId;
    private static PlayerPresenceSnapshotPayload pendingPresence;
    private static Identifier dimension;
    private static Map<UUID, PlayerPresence> players = Map.of();
    private static ObserverMode localMode;
    private static PublicMatchView view;
    private static CountdownProjection countdown;

    private ClientAudienceState() {}

    public static void receive(PlayerPresenceSnapshotPayload payload) {
        var room = ClientRoomState.view();
        if (room == null) { pendingPresence = payload; return; }
        if (!room.roomEpoch().equals(payload.roomEpoch())) return;
        pendingPresence = null;
        if (!Objects.equals(match, payload.matchId()) || localMode != payload.localObserverMode()
                || !Objects.equals(observerSessionId, payload.observerSessionId())) {
            net.methanium.veiled.client.history.ClientMatchHistory.observerEnded();
            net.methanium.veiled.client.recap.ClientMatchRecapStore.observerAdmissionChanged(observerSessionId, payload.observerSessionId());
            net.methanium.veiled.client.voice.VeiledSpatialVoice.reset();
            net.methanium.veiled.client.screen.diagram.ClientDiagramModels.clear();
            net.methanium.veiled.client.observer.ClientObserverGrimoireState.invalidate();
            net.methanium.veiled.client.observer.ClientObserverMeetingState.clear();
            view = null;
            countdown = null;
            if (Minecraft.getInstance().player != null) ObserverPortalCollisionPolicy.clear(Minecraft.getInstance().player);
        }
        match = payload.matchId();
        dimension = payload.dimension();
        players = payload.players();
        localMode = payload.localObserverMode();
        observerSessionId = payload.observerSessionId();
        if (localMode != null) net.methanium.veiled.client.recap.ClientMatchRecapStore.awaiting(match);
        if (localMode != null) net.methanium.veiled.client.hud.ClientUiState.acceptMatch(match);
        if (localMode == null && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.ObserverScreen)
            Minecraft.getInstance().gui.setScreen(null);
    }

    public static void roomUpdated() {
        var pending = pendingPresence;
        if (pending != null) receive(pending);
    }

    public static UUID observerSessionId() { return observerSessionId; }
    public static UUID matchId() { return match; }

    public static void receive(PublicMatchView next) {
        if (localMode == null || !next.matchId().equals(match)) return;
        if (view != null && view.revision() == next.revision() && view.sampledTick() == next.sampledTick()
                && !view.equals(next))
            net.methanium.veiled.Veiled.LOGGER.warn("Conflicting observer public snapshot for match {}, revision {}, tick {}",
                next.matchId(), next.revision(), next.sampledTick());
        if (view != null && (view.revision() > next.revision()
                || view.revision() == next.revision() && view.sampledTick() >= next.sampledTick())) return;
        if (next.actionsHead() != null) net.methanium.veiled.client.history.ClientMatchHistory.announce(
            next.matchId(), true, next.actionsHead(), next.declarationsHead());
        view = net.methanium.veiled.client.history.ClientMatchHistory.attach(next);
        net.methanium.veiled.client.screen.diagram.ClientDiagramModels.accept(view);
        net.methanium.veiled.client.hud.ClientUiState.acceptMatch(next.matchId());
        countdown = CountdownProjection.sample(next.ticksRemaining(), net.methanium.veiled.client.hud.ClientUiState.clientTick(), next.paused());
    }

    public static void historyUpdated() {
        if (localMode != null && view != null) view = net.methanium.veiled.client.history.ClientMatchHistory.attach(view);
    }

    public static void receive(net.methanium.veiled.network.view.gameplay.publicview.MatchClockView clock) {
        if (localMode == null || view == null) return;
        var next = clock.applyTo(view);
        if (next != view) receive(next);
    }

    public static PlayerPresence presence(UUID id) { return players.getOrDefault(id, PlayerPresence.LOBBY); }
    public static boolean isOrdinaryObserver(UUID id) { return presence(id) == PlayerPresence.OBSERVER; }
    public static boolean isObserving(UUID id) {
        return presence(id) == PlayerPresence.OBSERVER || presence(id) == PlayerPresence.ADMIN_OBSERVER;
    }
    public static boolean isLocalOrdinaryObserver() { return localMode == ObserverMode.NORMAL; }
    public static boolean observing() { return localMode != null; }
    public static ObserverMode mode() { return localMode; }
    public static ClientObserverView view() { return view == null || localMode == null ? null : new ClientObserverView(view, localMode); }
    public static long remainingTicks() {
        return countdown == null ? -1 : countdown.remaining(net.methanium.veiled.client.hud.ClientUiState.clientTick());
    }
    public static boolean inObservedMatch() {
        var level = Minecraft.getInstance().level;
        return match != null && localMode != null && level != null && level.dimension().identifier().equals(dimension);
    }
    public static boolean inMatchDimension() {
        var level = Minecraft.getInstance().level;
        return match != null && dimension != null && level != null
            && level.dimension().identifier().equals(dimension);
    }
    public static boolean ended(UUID id) {
        if (!Objects.equals(match, id)) return false;
        boolean observing = localMode != null;
        clear();
        return observing;
    }
    public static void clear() {
        net.methanium.veiled.client.history.ClientMatchHistory.observerEnded();
        net.methanium.veiled.client.voice.VeiledSpatialVoice.reset();
        net.methanium.veiled.client.screen.diagram.ClientDiagramModels.clear();
        match = null;
        observerSessionId = null;
        pendingPresence = null;
        dimension = null;
        players = Map.of();
        localMode = null;
        view = null;
        countdown = null;
        net.methanium.veiled.client.observer.ClientObserverGrimoireState.invalidate();
        net.methanium.veiled.client.observer.ClientObserverMeetingState.clear();
        if (Minecraft.getInstance().player != null) ObserverPortalCollisionPolicy.clear(Minecraft.getInstance().player);
    }
}
