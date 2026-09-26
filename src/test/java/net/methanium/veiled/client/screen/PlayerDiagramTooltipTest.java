package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.information.GrimoireEntry;
import net.methanium.veiled.game.information.GrimoireMark;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.network.view.KnowledgeView;
import net.methanium.veiled.network.view.MeetingPublicView;
import net.methanium.veiled.network.view.NominationView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PlayerPublicView;
import net.methanium.veiled.network.view.TableLayoutView;

final class PlayerDiagramTooltipTest {
    @Test
    void grimoireSnapshotsKeepSeparateNightSections() {
        UUID alice = UUID.randomUUID();
        PlayerPublicView player = new PlayerPublicView(alice, "Alice", true, HandState.DOWN, 0);
        KnowledgeView firstNight = observation(alice, 0, GrimoireMark.protectedPlayer());
        KnowledgeView secondNight = observation(alice, 1, GrimoireMark.status("poisoned"));
        PlayerGameView view = view(player, List.of(firstNight, secondNight));
        DiagramPlayer diagramPlayer = new DiagramPlayer(player, new DiagramLocation.Seat(0), List.of());

        PlayerTooltipModel tooltip = PlayerDiagramTooltip.model(view, diagramPlayer);
        assertEquals(2, tooltip.knowledge().size());
        assertEquals(2, tooltip.knowledge().get(0).lines().size());
        assertEquals(2, tooltip.knowledge().get(1).lines().size());
    }

    private static KnowledgeView observation(UUID player, int round, GrimoireMark mark) {
        return new KnowledgeView(ObservationType.CUSTOM, player,
            InformationValue.grimoire(List.of(new GrimoireEntry(player, "monk", "GOOD", "VILLAGER", true, List.of(mark)))),
            "spy_grimoire", round, MatchPhase.NIGHT_RESOLUTION);
    }

    private static PlayerGameView view(PlayerPublicView player, List<KnowledgeView> knowledge) {
        return new PlayerGameView(UUID.randomUUID(), player.id(), MatchPhase.NIGHT_SELECTION, 0, 0L,
            "test", "test", "test", "GOOD", "VILLAGER", 0, 0, 0, List.of(), true, false, false, 0,
            List.of(), List.of(), knowledge, List.of(player), List.of(), null, List.of(), null,
            new NominationView(false, net.methanium.veiled.game.ability.TargetSpec.publicPlayer(true, true)),
            new TableLayoutView(1, 0), new MeetingPublicView(MeetingState.VOTING, null, List.of(), 0L, 0L), null, null);
    }
}
