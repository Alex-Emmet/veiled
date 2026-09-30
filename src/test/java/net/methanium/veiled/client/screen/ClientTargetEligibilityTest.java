package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.TargetLifeView;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.network.view.MeetingPublicView;
import net.methanium.veiled.network.view.NominationView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PlayerPublicView;
import net.methanium.veiled.network.view.TableLayoutView;

final class ClientTargetEligibilityTest {
    @Test
    void publicLifeCanBeUsedButHiddenAuthoritativeLifeCannot() {
        UUID self = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        PlayerGameView view = view(self, List.of(player(self, true), player(other, false)));

        var publicSpec = new TargetSpec(net.methanium.veiled.game.ability.TargetInputKind.PLAYER,
            1, 1, true, true, TargetLifeView.PUBLIC);
        var publicResult = ClientTargetEligibility.evaluate(view,
            snapshot(publicSpec), player(other, false));
        assertEquals(ClientTargetBlock.PUBLICLY_DEAD, publicResult.block());

        var authoritativeSpec = new TargetSpec(net.methanium.veiled.game.ability.TargetInputKind.PLAYER,
            1, 1, true, true, TargetLifeView.AUTHORITATIVE);
        var authoritativeResult = ClientTargetEligibility.evaluate(view,
            snapshot(authoritativeSpec), player(other, false));
        assertTrue(authoritativeResult.selectable());

        assertEquals(ClientTargetBlock.PUBLICLY_DEAD, ClientTargetEligibility.evaluate(view,
            snapshot(authoritativeSpec), player(self, false)).block());
    }

    private static DiagramInteractionSnapshot snapshot(TargetSpec spec) {
        return new DiagramInteractionSnapshot(true, false, false, spec, Set.of(), null, null);
    }

    private static PlayerPublicView player(UUID id, boolean alive) {
        return new PlayerPublicView(id, id.toString(), alive, HandState.DOWN, 0);
    }

    private static PlayerGameView view(UUID self, List<PlayerPublicView> players) {
        return new PlayerGameView(UUID.randomUUID(), self, MatchPhase.NIGHT_SELECTION, 0, 0,
            new net.methanium.veiled.network.view.RolePublicView("test", "test", "test", "test", "test",
                "GOOD", "VILLAGER", 0, 0, 0), List.of(), true, false, false, 0,
            List.of(), List.of(), List.of(), List.of(), players, List.of(), null, List.of(), null,
            new NominationView(false, 3, TargetSpec.publicPlayer(true, true), List.of()),
            new TableLayoutView(players.size(), 0), new MeetingPublicView(MeetingState.DISCUSSION, null,
                List.of(), 0, 0), null, null);
    }
}
