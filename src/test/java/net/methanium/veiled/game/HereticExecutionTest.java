package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.action.AbilityExecutor;
import net.methanium.veiled.game.action.EffectResolver;
import net.methanium.veiled.game.action.ExecutionEffect;
import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.win.WinConditionEvaluator;

class HereticExecutionTest {
    @Test
    void namedPossibleRoleCommitsAWinFromSuccessfulExecution() {
        var session = TestSessionFactory.createConfiguredRoles("heretic", "chef", "monk", "soldier", "butler", "imp");
        var heretic = session.players().getFirst();
        ExpandedRoleTestSupport.assign(session, heretic, session.content().role("heretic"));
        var ability = ExpandedRoleTestSupport.ability(heretic, "heretic_name_role");
        var selected = new AbilityExecutor(session).executePending(new AbilityIntent(heretic.id(), ability.instanceId(),
            new AbilityTarget.RoleTarget("chef")));
        assertTrue(selected.successful());
        new EffectResolver(session).apply(java.util.List.of(selected), DeathCause.ABILITY);

        var target = session.players().get(1);
        var execution = session.execution().execute(new ExecutionEffect(heretic.id(), target.id(), true, null));
        assertTrue(execution.execution().died());
        assertEquals(net.methanium.veiled.game.role.Team.BAD,
            new WinConditionEvaluator(session).evaluate().orElseThrow().winningTeam());
    }
}
