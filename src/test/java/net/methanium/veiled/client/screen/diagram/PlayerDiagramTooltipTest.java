package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.grimoire.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.knowledge.information.value.InformationSubject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireEntry;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireMark;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.network.view.gameplay.participant.BadTeamMemberView;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.methanium.veiled.network.view.gameplay.publicview.MeetingPublicView;
import net.methanium.veiled.network.view.gameplay.participant.NominationView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView;
import net.methanium.veiled.network.view.gameplay.publicview.TableLayoutView;

final class PlayerDiagramTooltipTest {
    @Test
    void grimoireSnapshotsKeepSeparateNightSections() {
        UUID alice = UUID.randomUUID();
        PlayerPublicView player = new PlayerPublicView(alice, "Alice", true, HandState.DOWN, 0);
        KnowledgeView firstNight = observation(alice, 0, GrimoireMark.protectedPlayer());
        KnowledgeView secondNight = observation(alice, 1, GrimoireMark.status("poisoned"));
        PlayerGameView view = view(player, List.of(firstNight, secondNight), List.of());
        DiagramPlayer diagramPlayer = new DiagramPlayer(player, new DiagramLocation.Seat(0), List.of());

        PlayerTooltipModel tooltip = PlayerDiagramTooltip.model(view, diagramPlayer);
        assertEquals(2, tooltip.knowledge().size());
        assertEquals(2, tooltip.knowledge().get(0).lines().size());
        assertEquals(2, tooltip.knowledge().get(1).lines().size());
    }

    @Test
    void tooltipIdentifiesInstigatorAllyButOmitsNormalPlayersAndSelf() {
        UUID self = UUID.randomUUID();
        UUID instigator = UUID.randomUUID();
        PlayerPublicView selfPlayer = new PlayerPublicView(self, "Alice", true, HandState.DOWN, 0);
        PlayerPublicView ally = new PlayerPublicView(instigator, "Bob", true, HandState.DOWN, 1);
        PlayerGameView view = view(selfPlayer, List.of(), List.of(
            new BadTeamMemberView(self, RoleArchetype.ACCOMPLICE),
            new BadTeamMemberView(instigator, RoleArchetype.INSTIGATOR)
        ));

        PlayerTooltipModel allyTooltip = PlayerDiagramTooltip.model(view,
            new DiagramPlayer(ally, new DiagramLocation.Seat(1), List.of()));
        assertEquals(net.minecraft.network.chat.Component.translatable(
            "tooltip.veiled.bad_team.instigator"), allyTooltip.badTeamRelationship());

        PlayerPublicView normal = new PlayerPublicView(UUID.randomUUID(), "Carol", true, HandState.DOWN, 2);
        assertNull(PlayerDiagramTooltip.model(view,
            new DiagramPlayer(normal, new DiagramLocation.Seat(2), List.of())).badTeamRelationship());
        assertNull(PlayerDiagramTooltip.model(view,
            new DiagramPlayer(selfPlayer, new DiagramLocation.Seat(0), List.of())).badTeamRelationship());
    }

    private static KnowledgeView observation(UUID player, int round, GrimoireMark mark) {
        return new KnowledgeView(ObservationType.CUSTOM, new InformationSubject.Player(player),
            InformationValue.grimoire(List.of(new GrimoireEntry(player, "monk", "GOOD", "VILLAGER", true, List.of(mark)))),
            "spy_grimoire", round, MatchPhase.NIGHT_RESOLUTION);
    }

    private static PlayerGameView view(PlayerPublicView player, List<KnowledgeView> knowledge,
            List<BadTeamMemberView> badTeamMembers) {
        return new PlayerGameView(UUID.randomUUID(), player.id(), MatchPhase.NIGHT_SELECTION, 0, 0L,
            testRole(), List.of(), true, false, 0,
            List.of(), List.of(), knowledge, badTeamMembers, List.of(player), List.of(), null, null,
            new NominationView(false, 3, net.methanium.veiled.game.mechanics.ability.target.TargetSpec.publicPlayer(true, true), List.of()),
            new TableLayoutView(1, 0), new MeetingPublicView(MeetingState.VOTING, null, List.of(), 0L, 0L), null, null);
    }

    private static net.methanium.veiled.network.view.gameplay.publicview.RolePublicView testRole() {
        return new net.methanium.veiled.network.view.gameplay.publicview.RolePublicView("test", "test", "test", "test", "test",
            "GOOD", "VILLAGER", 0, 0, 0);
    }
}
