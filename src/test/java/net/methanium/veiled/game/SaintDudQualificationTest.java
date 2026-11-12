package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.history.RoleSnapshot;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

class SaintDudQualificationTest {
    @Test
    void saintQualifiesWhenExecutionAbilityWorks() {
        var session = ExpandedRoleTestSupport.session("saint", "chef", "imp");
        var saint = session.players().getFirst();
        assertEquals(Team.GOOD, saint.role().definition().team());
        var execution = ExecutionRecord.successful(session.round(), 10, saint.id(),
            new RoleSnapshot("saint", Team.GOOD, RoleArchetype.BURDENER), 1L, null);
        saint.markDead();

        var result = ExpandedRoleTestSupport.trigger(session, 0, "saint_execution_qualify",
            new GameEvent.PlayerExecuted(execution));
        session.applyAbilityResolutions(List.of(result));

        assertTrue(saint.role().memory().getOrDefault(CoreMemoryKeys.SAINT_EXECUTION_QUALIFIED, false));
        assertEquals("saint_executed", session.winConditions().evaluate().orElseThrow().ruleId());
        assertEquals(Team.BAD, session.winConditions().evaluate().orElseThrow().winningTeam());
    }

    @Test
    void devouredSaintExecutionDoesNotQualifyFromHistoryAlone() {
        var session = ExpandedRoleTestSupport.session("saint", "devourer", "chef", "imp");
        var saint = session.players().getFirst();
        var devourer = session.players().get(1);
        session.statuses().apply(new net.methanium.veiled.game.action.StatusApplication(devourer.id(), saint.id(),
            net.methanium.veiled.game.core.CoreStatuses.DEVOURED, 0,
            new net.methanium.veiled.game.status.StatusLifetime.SourceDeath()),
            new net.methanium.veiled.game.action.EffectProvenance(devourer.id(), java.util.UUID.randomUUID(), "test_devour"));
        var execution = ExecutionRecord.successful(session.round(), 10, saint.id(),
            new RoleSnapshot("saint", Team.GOOD, RoleArchetype.BURDENER), 1L, null);
        saint.markDead();

        var result = ExpandedRoleTestSupport.trigger(session, 0, "saint_execution_qualify",
            new GameEvent.PlayerExecuted(execution));
        session.applyAbilityResolutions(List.of(result));
        assertFalse(saint.role().memory().getOrDefault(CoreMemoryKeys.SAINT_EXECUTION_QUALIFIED, false));

        session.statuses().expireSourceDeath(devourer.id());
        assertFalse(saint.role().memory().getOrDefault(CoreMemoryKeys.SAINT_EXECUTION_QUALIFIED, false));
    }
}
