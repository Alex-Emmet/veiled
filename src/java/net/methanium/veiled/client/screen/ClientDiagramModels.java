package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.client.ClientRoomSession;
import net.methanium.veiled.network.view.*;

public final class ClientDiagramModels {
    private record Key(ClientRoomSession.Token connection, UUID match, UUID viewer,
            List<PlayerPublicView> players, List<UUID> board, List<AbilityView> abilities) {}
    private static Key participantKey, observerKey;
    private static PlayerDiagramModel participant, observer;

    private ClientDiagramModels() {}

    public static void accept(PlayerGameView view) {
        var key = new Key(ClientRoomSession.token(), view.matchId(), view.selfId(), view.players(),
            view.meeting() == null ? List.of() : view.meeting().boardOccupants(), view.abilities());
        if (key.equals(participantKey)) return;
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.CLIENT_DIAGRAM_BUILD)) {
            participant = PlayerDiagramModel.from(view);
            participantKey = key;
        }
    }

    public static void accept(PublicMatchView view) {
        var key = new Key(ClientRoomSession.token(), view.matchId(), null, view.players(),
            view.meeting().boardOccupants(), List.of());
        if (key.equals(observerKey)) return;
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.CLIENT_DIAGRAM_BUILD)) {
            observer = PlayerDiagramModel.from(view);
            observerKey = key;
        }
    }

    static PlayerDiagramModel participant(PlayerGameView view) { accept(view); return participant; }
    static PlayerDiagramModel observer(PublicMatchView view) { accept(view); return observer; }

    public static void clear() {
        participantKey = null;
        observerKey = null;
        participant = null;
        observer = null;
    }
}
