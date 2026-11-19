package net.methanium.veiled.game.role.protection;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.model.GameConfigBuilder;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.role.RoleSnapshot;

class MartyrTest {
    private static final int START_DAY = 2;

    @Test
    void executionBeforeConfiguredDayDoesNotQualify() {
        var session = session();
        var martyr = session.players().getFirst();

        assertTrue(!available(session, martyr, 1));
    }

    @Test
    void executionOnConfiguredDayQualifies() {
        var session = session();
        var martyr = session.players().getFirst();

        assertTrue(available(session, martyr, START_DAY));
    }

    @Test
    void executionAfterConfiguredDayQualifies() {
        var session = session();
        var martyr = session.players().getFirst();

        assertTrue(available(session, martyr, START_DAY + 1));
    }

    private static GameSession session() {
        GameConfigBuilder b = TestSessionFactory.fastConfig();
        b.setRoleRule("martyrStartDay", Integer.toString(START_DAY));
        var session = TestSessionFactory.createConfiguredRoles(b.build(), "martyr", "monk", "soldier", "spy", "imp");
        for (var player : session.players()) ExpandedRoleTestSupport.assign(session, player, player.role().definition());
        return session;
    }

    private static boolean available(GameSession session, net.methanium.veiled.game.participant.player.GamePlayer martyr,
            int round) {
        var definition = martyr.role().definition();
        var snapshot = new RoleSnapshot(definition.id(), definition.team(), definition.archetype());
        var ability = ExpandedRoleTestSupport.ability(martyr, "martyr_execution_qualify");
        return ability.definition().eventRule().matches(session, martyr, ability,
            new GameEvent.PlayerExecuted(ExecutionRecord.successful(round, round, martyr.id(), snapshot, 1L, null)));
    }
}
