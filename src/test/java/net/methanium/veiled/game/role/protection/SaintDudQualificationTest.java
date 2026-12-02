package net.methanium.veiled.game.role.protection;

import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.role.RoleSnapshot;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

class SaintDudQualificationTest {
    @Test
    void saintQualifiesWhenExecutionAbilityWorks() {
        var session = ExpandedRoleTestSupport.session("saint", "chef", "imp");
        var saint = session.players().getFirst();
        assertEquals(Team.GOOD, saint.role().definition().team());
        executeSaint(session);

        assertTrue(saint.role().memory().getOrDefault(CoreMemoryKeys.SAINT_EXECUTION_QUALIFIED, false));
        assertEquals("saint_executed", session.winConditions().evaluate().orElseThrow().ruleId());
        assertEquals(Team.BAD, session.winConditions().evaluate().orElseThrow().winningTeam());
    }

    @Test
    void devouredSaintExecutionDoesNotQualifyFromHistoryAlone() {
        var session = ExpandedRoleTestSupport.session("saint", "devourer", "chef", "imp");
        var saint = session.players().getFirst();
        var devourer = session.players().get(1);
        session.statuses().apply(new net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication(devourer.id(), saint.id(),
            net.methanium.veiled.game.content.core.CoreStatuses.DEVOURED, 0,
            new net.methanium.veiled.game.mechanics.status.StatusLifetime.SourceDeath()),
            new net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance(devourer.id(), java.util.UUID.randomUUID(), "test_devour"));
        executeSaint(session);
        assertFalse(saint.role().memory().getOrDefault(CoreMemoryKeys.SAINT_EXECUTION_QUALIFIED, false));

        session.statuses().expireSourceDeath(devourer.id());
        assertFalse(saint.role().memory().getOrDefault(CoreMemoryKeys.SAINT_EXECUTION_QUALIFIED, false));
    }

    private static void executeSaint(net.methanium.veiled.game.session.state.GameSession session) {
        var saint = session.players().getFirst();
        var execution = ExecutionRecord.successful(session.round(), 10, saint.id(),
            new RoleSnapshot("saint", Team.GOOD, RoleArchetype.BURDENER), 1L, null);
        saint.markDead();
        var result = ExpandedRoleTestSupport.trigger(session, 0, "saint_execution_qualify",
            new GameEvent.PlayerExecuted(execution));
        session.applyAbilityResolutions(List.of(result));
    }
}
