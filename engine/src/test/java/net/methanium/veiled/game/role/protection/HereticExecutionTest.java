package net.methanium.veiled.game.role.protection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionEffect;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.win.rules.WinConditionEvaluator;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.Test;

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
        new EffectResolver(session).apply(List.of(selected), DeathCause.ABILITY);

        var target = session.players().get(1);
        var execution = session.execution().execute(new ExecutionEffect(heretic.id(), target.id(), true, null));
        assertTrue(execution.execution().died());
        assertEquals(Team.BAD,
            new WinConditionEvaluator(session).evaluate().orElseThrow().winningTeam());
    }

    @Test
    void deathAndRevivalInEvaluationTickExpireHereticDeclaration() {
        for (boolean applyBeforeRevival : List.of(false, true)) {
            var session = freeDay();
            var declared = evaluateDeclaration(session);
            if (!applyBeforeRevival) reviveHereticInSameTick(session);
            new EffectResolver(session).apply(List.of(declared), DeathCause.ABILITY);
            if (applyBeforeRevival) reviveHereticInSameTick(session);
            assertEquals(declared.effects().executionRegistrationWins().getFirst().ownerLife(),
                session.committedEffects().executionRegistrationWins().getFirst().ownerLife());

            executeChef(session);
            assertTrue(session.committedEffects().executionWins().isEmpty());
        }
    }

    @Test
    void declarationAfterSameTickRevivalUsesTheNewLifeThroughTheDerivedClaim() {
        var session = freeDay();
        reviveHereticInSameTick(session);
        new EffectResolver(session).apply(List.of(evaluateDeclaration(session)), DeathCause.ABILITY);

        executeChef(session);
        assertTrue(session.committedEffects().activeWinClaims().stream()
            .anyMatch(claim -> claim.ruleId().equals("heretic_execution")));

        reviveHereticInSameTick(session);
        assertTrue(session.committedEffects().activeWinClaims().isEmpty());
    }

    private static GameSession freeDay() {
        var session = ExpandedRoleTestSupport.session("heretic", "chef", "monk", "soldier", "butler", "imp");
        SessionTestAccess.beginFreeDay(session, 0);
        return session;
    }

    private static AbilityResolution evaluateDeclaration(GameSession session) {
        var declared = ExpandedRoleTestSupport.resolve(session, 0, "heretic_name_role", new AbilityTarget.RoleTarget("chef"));
        assertTrue(declared.successful());
        return declared;
    }

    private static void reviveHereticInSameTick(GameSession session) {
        long tick = session.currentTick();
        var heretic = session.players().getFirst().id();
        session.deaths().resolve(heretic, DeathCause.ABILITY);
        session.life().revive(heretic).orElseThrow();
        assertEquals(tick, session.currentTick());
    }

    private static void executeChef(GameSession session) {
        var players = session.players();
        var execution = session.execution().execute(new ExecutionEffect(players.getFirst().id(), players.get(1).id(), true, null));
        assertTrue(execution.execution().died());
    }
}
