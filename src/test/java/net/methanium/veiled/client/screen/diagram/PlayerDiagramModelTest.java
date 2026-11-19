package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.network.view.gameplay.publicview.MeetingPublicView;
import net.methanium.veiled.network.view.gameplay.participant.NominationView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView;
import net.methanium.veiled.network.view.gameplay.publicview.TableLayoutView;

final class PlayerDiagramModelTest {
    @Test void publicProjectionContainsOnlyPublicPlayersAndBoardPlacement() {
        UUID alice = UUID.randomUUID(), bob = UUID.randomUUID();
        var participant = view(List.of(player(alice, 0), player(bob, 1)), List.of(bob), List.of());
        var publicView = new net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView(participant.matchId(), 1, 0,
            participant.phase(), participant.round(), participant.ticksRemaining(), participant.players(), participant.publicActions(),
            participant.publicRoster(), participant.publicParameters(), participant.tableLayout(), participant.meeting(),
            participant.clientTiming(), participant.result(), participant.publicDeclarations(), participant.paused());
        var model = PlayerDiagramModel.from(publicView);
        assertEquals(bob, model.executionSlots().get(0).player().id());
        assertFalse(model.seats().containsKey(1));
        assertTrue(model.players().stream().allMatch(player -> player.ownActions().isEmpty()));
    }

    @Test
    void boardOccupantMovesOffSeatAndReturnsAfterRemoval() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        List<PlayerPublicView> players = List.of(player(alice, 0), player(bob, 1));
        PlayerDiagramModel onBoard = PlayerDiagramModel.from(view(players, List.of(bob), List.of()));
        assertEquals(alice, onBoard.seats().get(0).player().id());
        assertFalse(onBoard.seats().containsKey(1));
        assertEquals(bob, onBoard.executionSlots().get(0).player().id());

        PlayerDiagramModel removed = PlayerDiagramModel.from(view(players, List.of(), List.of()));
        assertEquals(bob, removed.seats().get(1).player().id());
    }

    @Test
    void selectedActionFollowsPlayerAndMarksEverySelectedTarget() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID carol = UUID.randomUUID();
        AbilityView action = new AbilityView(UUID.randomUUID(), "shabaloth_kill", "name", "description", "kill", 1,
            TargetSpec.exactlyPlayers(2, true, true), AbilityTargetData.players(List.of(bob, carol)),
            net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement.REQUIRED,
            net.methanium.veiled.game.mechanics.action.night.NightDecisionState.SELECTED, false, true, true);
        PlayerDiagramModel model = PlayerDiagramModel.from(view(
            List.of(player(alice, 0), player(bob, 1), player(carol, 2)), List.of(bob), List.of(action)));

        DiagramPlayer bobOnBlock = model.executionSlots().get(0);
        assertEquals(bob, bobOnBlock.player().id());
        assertEquals("kill", bobOnBlock.ownActions().getFirst().presentationId());
        assertEquals(1, model.seats().get(2).ownActions().size());
        assertTrue(model.executionSlots().get(0).ownActions().contains(action));
    }

    private static PlayerPublicView player(UUID id, int seat) {
        return new PlayerPublicView(id, id.toString(), true, HandState.DOWN, seat);
    }

    private static PlayerGameView view(List<PlayerPublicView> players, List<UUID> board, List<AbilityView> abilities) {
        return new PlayerGameView(UUID.randomUUID(), players.getFirst().id(), MatchPhase.NIGHT_SELECTION, 0, 0L,
            new net.methanium.veiled.network.view.gameplay.publicview.RolePublicView("test", "test", "test", "test", "test",
                "GOOD", "VILLAGER", 0, 0, 0), List.of(), true, false, 0,
            abilities, List.of(), List.of(), List.of(), players, List.of(), null, null,
            new NominationView(false, 3, TargetSpec.publicPlayer(true, true), List.of()), new TableLayoutView(players.size(), 2), new MeetingPublicView(MeetingState.VOTING, null, board, 0L, 0L),
            null, null);
    }
}
