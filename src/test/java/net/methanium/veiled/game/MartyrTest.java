package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.role.RoleRuleConfig;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.history.RoleSnapshot;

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
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 5, 1, 5, 1, 1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            3, 3, 1, 5, 1.0, new RoleRuleConfig(Map.of("martyrStartDay", Integer.toString(START_DAY))));
        var session = TestSessionFactory.createConfiguredRoles(config, "martyr", "monk", "soldier", "spy", "imp");
        for (var player : session.players()) ExpandedRoleTestSupport.assign(session, player, player.role().definition());
        return session;
    }

    private static boolean available(GameSession session, net.methanium.veiled.game.player.GamePlayer martyr,
            int round) {
        var definition = martyr.role().definition();
        var snapshot = new RoleSnapshot(definition.id(), definition.team(), definition.archetype());
        var ability = ExpandedRoleTestSupport.ability(martyr, "martyr_execution_qualify");
        return ability.definition().eventRule().matches(session, martyr, ability,
            new GameEvent.PlayerExecuted(ExecutionRecord.successful(round, round, martyr.id(), snapshot, 1L, null)));
    }
}
