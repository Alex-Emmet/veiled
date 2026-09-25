package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.network.view.AbilityTargetData;
import net.methanium.veiled.network.view.AbilityView;
import net.methanium.veiled.network.view.MeetingPublicView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PlayerPublicView;
import net.methanium.veiled.network.view.TableLayoutView;

final class PlayerDiagramModelTest {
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
<<<<<<< HEAD
        AbilityView action = new AbilityView(UUID.randomUUID(), "shabaloth_kill", "name", "description", "kill", true, false, 1,
            TargetSpec.exactlyPlayers(2, true, true), AbilityTargetData.players(List.of(bob, carol)), false, true, true);
=======
        AbilityView action = new AbilityView(UUID.randomUUID(), "shabaloth_kill", "name", "description", "kill", 1,
            TargetSpec.exactlyPlayers(2, true, true), AbilityTargetData.players(List.of(bob, carol)),
            net.methanium.veiled.game.ability.ChoiceRequirement.REQUIRED,
            net.methanium.veiled.game.action.NightDecisionState.SELECTED, false, true, true);
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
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
            "test", "test", "test", "GOOD", "VILLAGER", 0, 0, 0, List.of(), true, false, 0,
            abilities, List.of(), List.of(), players, List.of(), null, List.of(), List.of(), null,
            new TableLayoutView(players.size(), 2), new MeetingPublicView(MeetingState.VOTING, null, board, 0L, 0L),
            null, null);
    }
}
