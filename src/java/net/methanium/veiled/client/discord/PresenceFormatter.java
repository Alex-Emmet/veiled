package net.methanium.veiled.client.discord;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.client.presentation.ClientText;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView;
import net.minecraft.network.chat.Component;

final class PresenceFormatter {
    private PresenceFormatter() {}

    static PresenceSnapshot menu() {
        return new PresenceSnapshot("Idling...", "In the main menu", "veiled_logo");
    }

    static PresenceSnapshot lobby(int waitingPlayers, LastMatchPresence last) {
        return last == null
            ? new PresenceSnapshot("Waiting for a game", "Players waiting: " + waitingPlayers, "veiled_logo")
            : new PresenceSnapshot("Last: " + last.role() + " (" + last.team() + ")",
                "Winner: " + last.winningTeam() + " - " + waitingPlayers + " waiting", "veiled_logo");
    }

    static PresenceSnapshot game(PlayerGameView view) {
        int night = switch (view.phase()) {
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> view.round() + 1;
            default -> view.round();
        };
        long living = view.players().stream().filter(PlayerPublicView::alive).count();
        String phase = view.phase() == MatchPhase.STARTING ? "Starting" : "Night " + night;
        return new PresenceSnapshot(phase + " - " + living + "/" + view.players().size() + " alive",
            view.alive() ? "They are alive" : "They are dead", "veiled_logo");
    }

    // Only call with a completed result. Never cache or publish a role during gameplay.
    static LastMatchPresence result(PlayerGameView view) {
        if (view.result() == null) return null;
        var player = view.result().players().stream().filter(entry -> entry.id().equals(view.selfId())).findFirst();
        if (player.isEmpty()) return null;
        var role = ClientBookReferenceState.role(player.get().finalRoleId()).orElse(view.ownRole());
        if (role == null) return null;
        return new LastMatchPresence(view.matchId(), Component.translatable(role.name()).getString(),
            ClientText.team(role.team()).getString(), ClientText.team(view.result().winningTeam()).getString());
    }
}
