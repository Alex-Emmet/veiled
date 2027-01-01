package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;
import net.methanium.veiled.client.session.ClientNightInput;

class LunaticDiagramProjectionTest {
    private GameSession fixture() {
        var session = TestSessionFactory.createConfiguredRoles("lunatic", "imp", "lunatic", "soldier");
        session.absentGoodRoles().initialize();
        session.selectedRoles().presentLunatic(session.players().get(0), "imp");
        session.selectedRoles().presentLunatic(session.players().get(2), "imp");
        var observer = session.players().get(1);
        PlayerTestAccess.addAbility(observer, session.newAbilityInstance(observer, session.content().ability("imp_kill")));
        SessionTestAccess.beginLunaticNight(session);
        return session;
    }

    @Test void oneIncomingBadgeAggregatesSourcesWithoutMergingIntoTheRealAttack() {
        var session = fixture();
        var target = session.players().get(3);
        for (int actor : List.of(0, 1, 2)) {
            var player = session.players().get(actor);
            session.selectAbility(player.id(), player.abilities().getFirst().instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        }
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        var view = new PlayerViewService().build(session, session.players().get(1).id());
        var diagramPlayer = PlayerDiagramModel.from(view).players().stream().filter(value -> value.player().id().equals(target.id())).findFirst().orElseThrow();
        var badges = DiagramBadge.resolve(view, diagramPlayer, DiagramInteractionSnapshot.inactive());
        assertEquals(1, badges.stream().filter(value -> value == DiagramBadge.LUNATIC_KILL).count());
        assertEquals(List.of(DiagramBadge.IMP_KILL.texture()), SeatAction.of(view, target.id(), DiagramInteractionSnapshot.inactive()).stream().map(SeatAction::icon).toList());
        assertEquals(2, LunaticDiagramProjection.choicesForTarget(view, target.id()).size());
        var tooltip = PlayerDiagramTooltip.model(view, diagramPlayer);
        assertTrue(tooltip.knowledge().stream().anyMatch(section -> section.lines().size() == 2));
        session.actions().beginNight();
        var next = new PlayerViewService().build(session, session.players().get(1).id());
        assertTrue(LunaticDiagramProjection.choicesForTarget(next, target.id()).isEmpty());
    }

    @Test void incomingChangesStayAutomaticallyConfirmedWithoutCreatingPopupInput() {
        var session = fixture();
        var source = session.players().getFirst();
        var observer = session.players().get(1);
        session.selectAbility(observer.id(), observer.abilities().getFirst().instanceId(), new AbilityTarget.PlayerTarget(session.players().get(3).id()));
        var before = ClientNightInput.from(new PlayerViewService().build(session, observer.id()));
        assertFalse(before.pending());
        session.selectAbility(source.id(), source.abilities().getFirst().instanceId(), new AbilityTarget.PlayerTarget(observer.id()));
        var after = ClientNightInput.from(new PlayerViewService().build(session, observer.id()));
        assertFalse(after.pending());
        assertFalse(after.hasNewInputComparedTo(before));
        var self = new PlayerViewService().build(session, source.id());
        assertFalse(self.roleState().knownLunaticPlayers().contains(source.id()));
    }
}
