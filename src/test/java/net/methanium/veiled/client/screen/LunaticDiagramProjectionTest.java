package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.*;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.network.PlayerViewService;
import net.methanium.veiled.client.ClientNightInput;

class LunaticDiagramProjectionTest {
    private GameSession fixture() {
        var session = TestSessionFactory.createLaterNightSelection(4);
        for (int index = 0; index < 4; index++) {
            var player = session.players().get(index);
            player.abilities().clear();
            player.setRole(new RoleInstance(session.content().role(index == 1 ? "imp" : index == 3 ? "soldier" : "lunatic")));
            if (index != 1 && index != 3) session.selectedRoles().presentLunatic(player, "imp");
        }
        var observer = session.players().get(1);
        observer.abilities().add(session.newAbilityInstance(observer, session.content().ability("imp_kill")));
        session.lunaticObservations().initialize();
        session.actions().beginNight();
        return session;
    }

    @Test void oneIncomingBadgeAggregatesSourcesWithoutMergingIntoTheRealAttack() {
        var session = fixture();
        var target = session.players().get(3);
        for (int actor : List.of(0, 1, 2)) {
            var player = session.players().get(actor);
            session.selectAbility(player.id(), player.abilities().getFirst().instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        }
        session.nightResponses().forceConfirmAll("test");
        session.actions().lockAllAndSnapshot();
        var view = new PlayerViewService().build(session, session.players().get(1).id());
        var diagramPlayer = PlayerDiagramModel.from(view).players().stream().filter(value -> value.player().id().equals(target.id())).findFirst().orElseThrow();
        var badges = DiagramBadge.resolve(view, diagramPlayer, DiagramInteractionSnapshot.inactive(), List.of());
        assertEquals(1, badges.stream().filter(value -> value == DiagramBadge.LUNATIC_KILL).count());
        assertTrue(badges.contains(DiagramBadge.IMP_KILL));
        assertEquals(2, LunaticDiagramProjection.choicesForTarget(view, target.id()).size());
        var tooltip = PlayerDiagramTooltip.model(view, diagramPlayer);
        assertTrue(tooltip.knowledge().stream().anyMatch(section -> section.lines().size() == 2));
        session.actions().beginNight();
        var next = new PlayerViewService().build(session, session.players().get(1).id());
        assertTrue(LunaticDiagramProjection.choicesForTarget(next, target.id()).isEmpty());
    }

    @Test void incomingChangesRequireConfirmationWithoutCreatingPopupInput() {
        var session = fixture();
        var source = session.players().getFirst();
        var observer = session.players().get(1);
        session.selectAbility(observer.id(), observer.abilities().getFirst().instanceId(), new AbilityTarget.PlayerTarget(session.players().get(3).id()));
        session.confirmNightResponse(observer.id(), session.round(), session.nightResponses().confirmation(observer.id()).revision());
        var before = ClientNightInput.from(new PlayerViewService().build(session, observer.id()));
        assertFalse(before.pending());
        session.selectAbility(source.id(), source.abilities().getFirst().instanceId(), new AbilityTarget.PlayerTarget(observer.id()));
        var after = ClientNightInput.from(new PlayerViewService().build(session, observer.id()));
        assertTrue(after.pending());
        assertTrue(after.confirmationPending());
        assertFalse(after.hasNewInputComparedTo(before));
        var self = new PlayerViewService().build(session, source.id());
        assertFalse(self.knownLunaticPlayers().contains(source.id()));
    }
}
