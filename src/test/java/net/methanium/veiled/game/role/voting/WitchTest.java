package net.methanium.veiled.game.role.voting;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;

class WitchTest {
    @BeforeEach
    void initializeContent() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void cursedNominatorDiesAndCurseIsConsumedOnce() {
        GameSession session = cursedSession();
        var witch = session.players().getFirst();
        var target = session.players().get(1);
        session.resolveEvent(new GameEvent.PlayerNominated(target.id(), session.players().get(2).id(), 1, 1));

        assertFalse(target.alive());
        assertTrue(session.statuses().find(target, CoreStatuses.WITCH_CURSE, witch.id()).isEmpty());
        session.resolveEvent(new GameEvent.PlayerNominated(target.id(), session.players().get(3).id(), 1, 2));
        assertEqualsOneDeath(session, target.id());
    }

    @Test
    void curseDoesNotTriggerAfterWitchDies() {
        GameSession session = cursedSession();
        var witch = session.players().getFirst();
        var target = session.players().get(1);
        witch.markDead();

        session.resolveEvent(new GameEvent.PlayerNominated(target.id(), session.players().get(2).id(), 1, 1));

        assertTrue(target.alive());
        assertTrue(session.statuses().find(target, CoreStatuses.WITCH_CURSE, witch.id()).isPresent());
    }

    private static GameSession cursedSession() {
        GameSession session = setup(5);
        var witch = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new StatusApplication(witch.id(), target.id(), CoreStatuses.WITCH_CURSE, 1));
        return session;
    }

    @Test
    void threeLivingPlayersDoNotTriggerCurse() {
        GameSession session = setup(5);
        var witch = session.players().getFirst();
        var target = session.players().get(1);
        session.players().get(2).markDead();
        session.players().get(3).markDead();
        TestSessionFactory.applyStatus(session, new StatusApplication(witch.id(), target.id(), CoreStatuses.WITCH_CURSE, 1));

        session.resolveEvent(new GameEvent.PlayerNominated(target.id(), session.players().get(4).id(), 1, 1));

        assertTrue(target.alive());
        assertTrue(session.statuses().find(target, CoreStatuses.WITCH_CURSE, witch.id()).isPresent());
    }

    private static GameSession setup(int players) {
        GameSession session = TestSessionFactory.create(players);
        for (int index = 0; index < players; index++) {
            var player = session.players().get(index);
            PlayerTestAccess.setRole(player, new RoleInstance(RoleRegistry.get(index == 0 ? "witch" : "washerwoman")));
            if (index == 0) PlayerTestAccess.addAbility(player, new AbilityInstance(AbilityRegistry.get("witch_trigger")));
        }
        return session;
    }

    private static void assertEqualsOneDeath(GameSession session, java.util.UUID player) {
        org.junit.jupiter.api.Assertions.assertEquals(1L, session.ledger().deaths().stream()
            .filter(death -> death.victim().equals(player)).count());
    }
}
