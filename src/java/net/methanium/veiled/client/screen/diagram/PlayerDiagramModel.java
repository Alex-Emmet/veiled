package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView;

sealed interface DiagramLocation {
    record Seat(int index) implements DiagramLocation {}
    record Execution(int index) implements DiagramLocation {}
}

record DiagramPlayer(PlayerPublicView player, DiagramLocation location, List<AbilityView> ownActions) {}

record PlayerDiagramModel(List<DiagramPlayer> players, Map<Integer, DiagramPlayer> seats,
        Map<Integer, DiagramPlayer> executionSlots) {
    static PlayerDiagramModel from(PlayerGameView view) {
        Map<UUID, List<AbilityView>> actions = new HashMap<>();
        for (AbilityView ability : view.abilities()) {
            AbilityTargetData target = ability.selectedTarget();
            if (target == null || net.methanium.veiled.client.session.ClientNightInput.over(view, ability)) continue;
            for (UUID id : targetedPlayers(target)) actions.computeIfAbsent(id, ignored -> new ArrayList<>()).add(ability);
        }
        actions.replaceAll((ignored, values) -> List.copyOf(values));
        return project(view.players(), view.meeting() == null ? List.of() : view.meeting().boardOccupants(), actions);
    }

    static PlayerDiagramModel from(net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView view) {
        return project(view.players(), view.meeting().boardOccupants(), Map.of());
    }

    private static PlayerDiagramModel project(List<PlayerPublicView> publicPlayers, List<UUID> board,
            Map<UUID, List<AbilityView>> actions) {
        Map<UUID, Integer> executionIndex = new HashMap<>();
        for (int index = 0; index < board.size(); index++) executionIndex.put(board.get(index), index);
        List<DiagramPlayer> players = new ArrayList<>();
        Map<Integer, DiagramPlayer> seats = new HashMap<>();
        Map<Integer, DiagramPlayer> executions = new HashMap<>();
        for (PlayerPublicView player : publicPlayers) {
            Integer execution = executionIndex.get(player.id());
            DiagramLocation location = execution == null ? new DiagramLocation.Seat(player.seatIndex()) : new DiagramLocation.Execution(execution);
            DiagramPlayer diagramPlayer = new DiagramPlayer(player, location, actions.getOrDefault(player.id(), List.of()));
            players.add(diagramPlayer);
            if (location instanceof DiagramLocation.Seat seat) seats.put(seat.index(), diagramPlayer);
            else if (location instanceof DiagramLocation.Execution slot) executions.put(slot.index(), diagramPlayer);
        }
        return new PlayerDiagramModel(List.copyOf(players), Map.copyOf(seats), Map.copyOf(executions));
    }

    private static List<UUID> targetedPlayers(AbilityTargetData target) {
        return switch (target.kind()) {
            case PLAYER, PLAYER_LIST, PLAYER_ROLE_GUESS -> target.players();
            case GUESS_LIST -> target.guesses().stream().map(PlayerRoleGuess::player).distinct().toList();
            case NONE, TEXT, ROLE -> List.of();
            case PLAYER_DIRECTION -> target.players();
        };
    }
}
