package net.methanium.veiled.game.presentation;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;

final class BadTeamPlayerViewTest {
    @Test
    void projectedKnowledgeStaysPrivateAndRetainsLearnedTargetsAfterRoleChange() {
        var session = TestSessionFactory.createConfiguredRoles("prosecutor", "imp", "monk");
        var prosecutor = session.playersBySeat().getFirst();
        var imp = session.playersBySeat().get(1);
        var monk = session.playersBySeat().get(2);
        prosecutor.knowledge().add(new net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry(
            net.methanium.veiled.game.knowledge.information.delivery.ObservationType.CUSTOM,
            net.methanium.veiled.game.knowledge.information.value.InformationSubject.none(),
            net.methanium.veiled.game.knowledge.information.value.InformationValue.player(monk.id()),
            "prosecutor_target", 0, MatchPhase.STARTING));
        imp.knowledge().add(new net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry(
            net.methanium.veiled.game.knowledge.information.delivery.ObservationType.ROLE_ABSENT,
            net.methanium.veiled.game.knowledge.information.value.InformationSubject.none(),
            net.methanium.veiled.game.knowledge.information.value.InformationValue.roles(java.util.List.of("chef")),
            "instigator_safe_claims", 0, MatchPhase.STARTING));
        var projector = new PlayerViewService();
        assertEquals(java.util.List.of("prosecutor_target"), projector.build(session, prosecutor.id()).knowledge()
            .stream().map(entry -> entry.source()).toList());
        assertEquals(java.util.List.of("instigator_safe_claims"), projector.build(session, imp.id()).knowledge()
            .stream().map(entry -> entry.source()).toList());
        assertTrue(projector.build(session, monk.id()).knowledge().isEmpty());
        assertTrue(projector.build(session, monk.id()).badTeamMembers().isEmpty());
        session.roles().transform(prosecutor.id(), session.content().role("monk"));
        var changed = projector.build(session, prosecutor.id());
        assertEquals("monk", changed.ownRole().id());
        assertEquals(java.util.List.of("prosecutor_target"), changed.knowledge().stream().map(entry -> entry.source()).toList());
    }

    @Test
    void badPlayerSeesActualBadTeamButNotRecluse() {
        GameSession session = TestSessionFactory.create(4);
        var players = session.playersBySeat();
        GamePlayer imp = players.get(0);
        GamePlayer poisoner = players.get(1);
        GamePlayer spy = players.get(2);
        GamePlayer recluse = players.get(3);

        assign(session, imp, "imp");
        assign(session, poisoner, "poisoner");
        assign(session, spy, "spy");
        assign(session, recluse, "recluse");

        PlayerGameView view = new PlayerViewService().build(session, poisoner.id());
        Map<UUID, RoleArchetype> members = memberMap(view);

        assertEquals(RoleArchetype.INSTIGATOR, members.get(imp.id()));
        assertEquals(RoleArchetype.ACCOMPLICE, members.get(poisoner.id()));
        assertEquals(RoleArchetype.ACCOMPLICE, members.get(spy.id()));
        assertFalse(members.containsKey(recluse.id()));
    }

    @Test
    void goodPlayerReceivesNoBadTeamProjection() {
        GameSession session = TestSessionFactory.create(2);
        var players = session.playersBySeat();
        GamePlayer imp = players.get(0);
        GamePlayer villager = players.get(1);
        assign(session, imp, "imp");
        assign(session, villager, "monk");

        PlayerGameView view = new PlayerViewService().build(session, villager.id());

        assertTrue(view.badTeamMembers().isEmpty());
    }

    @Test
    void deadBadPlayerRemainsKnown() {
        GameSession session = TestSessionFactory.create(2);
        var players = session.playersBySeat();
        GamePlayer imp = players.get(0);
        GamePlayer poisoner = players.get(1);
        assign(session, imp, "imp");
        assign(session, poisoner, "poisoner");
        poisoner.markDead();

        PlayerGameView view = new PlayerViewService().build(session, imp.id());

        assertEquals(RoleArchetype.ACCOMPLICE, memberMap(view).get(poisoner.id()));
    }

    @Test
    void transformedAccompliceAppearsAsInstigator() {
        GameSession session = TestSessionFactory.create(3);
        var players = session.playersBySeat();
        GamePlayer oldImp = players.get(0);
        GamePlayer successor = players.get(1);
        GamePlayer poisoner = players.get(2);
        assign(session, oldImp, "imp");
        assign(session, successor, "scarlet_woman");
        assign(session, poisoner, "poisoner");
        oldImp.markDead();

        session.roles().transform(successor.id(), session.content().role("imp"));

        PlayerGameView view = new PlayerViewService().build(session, poisoner.id());

        assertEquals(RoleArchetype.INSTIGATOR, memberMap(view).get(successor.id()));
    }

    private static void assign(GameSession session, GamePlayer player, String roleId) {
        PlayerTestAccess.setRole(player, new RoleInstance(session.content().role(roleId)));
    }

    private static Map<UUID, RoleArchetype> memberMap(PlayerGameView view) {
        return view.badTeamMembers().stream()
            .collect(Collectors.toMap(member -> member.playerId(), member -> member.archetype()));
    }
}
