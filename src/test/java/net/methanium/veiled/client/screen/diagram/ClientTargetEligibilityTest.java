package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.target.TargetLifeView;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.network.view.gameplay.publicview.MeetingPublicView;
import net.methanium.veiled.network.view.gameplay.participant.NominationView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView;
import net.methanium.veiled.network.view.gameplay.publicview.TableLayoutView;

final class ClientTargetEligibilityTest {
    @Test
    void livingOnlyTargetsUsePublicLifeAndPrivateSelfLife() {
        UUID self = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        PlayerGameView view = view(self, List.of(player(self, true), player(other, false)));

        var publicSpec = new TargetSpec(net.methanium.veiled.game.mechanics.ability.target.TargetInputKind.PLAYER,
            1, 1, true, true, TargetLifeView.PUBLIC);
        var publicResult = ClientTargetEligibility.evaluate(view,
            snapshot(publicSpec), player(other, false));
        assertEquals(ClientTargetBlock.PUBLICLY_DEAD, publicResult.block());

        var authoritativeSpec = new TargetSpec(net.methanium.veiled.game.mechanics.ability.target.TargetInputKind.PLAYER,
            1, 1, true, true, TargetLifeView.AUTHORITATIVE);
        var authoritativeResult = ClientTargetEligibility.evaluate(view,
            snapshot(authoritativeSpec), player(other, false));
        assertEquals(ClientTargetBlock.PUBLICLY_DEAD, authoritativeResult.block());

        assertTrue(ClientTargetEligibility.evaluate(view,
            snapshot(authoritativeSpec), player(self, false)).selectable());
    }

    private static DiagramInteractionSnapshot snapshot(TargetSpec spec) {
        return new DiagramInteractionSnapshot(true, false, false, spec, Set.of(), null, null);
    }

    private static PlayerPublicView player(UUID id, boolean alive) {
        return new PlayerPublicView(id, id.toString(), alive, HandState.DOWN, 0);
    }

    private static PlayerGameView view(UUID self, List<PlayerPublicView> players) {
        return new PlayerGameView(UUID.randomUUID(), self, MatchPhase.NIGHT_SELECTION, 0, 0,
            new net.methanium.veiled.network.view.gameplay.publicview.RolePublicView("test", "test", "test", "test", "test",
                "GOOD", "VILLAGER", 0, 0, 0), List.of(), true, false, 0,
            List.of(), List.of(), List.of(), List.of(), players, List.of(), null, null,
            new NominationView(false, 3, TargetSpec.publicPlayer(true, true), List.of()),
            new TableLayoutView(players.size(), 0), new MeetingPublicView(MeetingState.DISCUSSION, null,
                List.of(), 0, 0), null, null);
    }
}
