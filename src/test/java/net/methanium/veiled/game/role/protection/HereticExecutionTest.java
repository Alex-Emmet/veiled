package net.methanium.veiled.game.role.protection;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;


import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionEffect;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.win.rules.WinConditionEvaluator;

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
        assertEquals(net.methanium.veiled.game.content.role.definition.Team.BAD,
            new WinConditionEvaluator(session).evaluate().orElseThrow().winningTeam());
    }
}
