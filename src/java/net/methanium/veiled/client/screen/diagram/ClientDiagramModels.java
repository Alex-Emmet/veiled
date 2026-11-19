package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.session.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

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
