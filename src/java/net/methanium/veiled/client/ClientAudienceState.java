package net.methanium.veiled.client;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.network.payload.match.PlayerPresenceSnapshotPayload;
import net.methanium.veiled.network.view.PlayerPresence;
import net.methanium.veiled.network.view.PublicMatchView;
import net.methanium.veiled.server.ObserverPortalCollisionPolicy;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

public final class ClientAudienceState {
    private static UUID match;
    private static Identifier dimension;
    private static Map<UUID, PlayerPresence> players = Map.of();
    private static ObserverMode localMode;
    private static PublicMatchView view;
    private static long sampledAt;

    private ClientAudienceState() {}

    public static void receive(PlayerPresenceSnapshotPayload payload) {
        if (!Objects.equals(match, payload.matchId()) || localMode != payload.localObserverMode()) {
            net.methanium.veiled.client.screen.ClientDiagramModels.clear();
            view = null;
            if (Minecraft.getInstance().player != null) ObserverPortalCollisionPolicy.clear(Minecraft.getInstance().player);
        }
        match = payload.matchId();
        dimension = payload.dimension();
        players = payload.players();
        localMode = payload.localObserverMode();
        if (localMode != null) net.methanium.veiled.client.recap.ClientMatchRecapStore.awaiting(match);
        if (localMode != null) net.methanium.veiled.client.hud.ClientUiState.acceptMatch(match);
        if (localMode == null && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.ObserverScreen)
            Minecraft.getInstance().gui.setScreen(null);
    }

    public static void receive(PublicMatchView next) {
        if (localMode == null || !next.matchId().equals(match) || view != null && view.revision() > next.revision()) return;
        view = next;
        net.methanium.veiled.client.screen.ClientDiagramModels.accept(next);
        net.methanium.veiled.client.hud.ClientUiState.acceptMatch(next.matchId());
        sampledAt = System.nanoTime();
    }

    public static void receive(net.methanium.veiled.network.view.MatchClockView clock) {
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
        return view == null || view.ticksRemaining() < 0 ? -1
            : view.paused() ? view.ticksRemaining()
            : Math.max(0, view.ticksRemaining() - (System.nanoTime() - sampledAt) / 50_000_000L);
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
        net.methanium.veiled.client.screen.ClientDiagramModels.clear();
        match = null;
        dimension = null;
        players = Map.of();
        localMode = null;
        view = null;
        if (Minecraft.getInstance().player != null) ObserverPortalCollisionPolicy.clear(Minecraft.getInstance().player);
    }
}
