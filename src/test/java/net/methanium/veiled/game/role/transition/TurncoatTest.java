package net.methanium.veiled.game.role.transition;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.RoleAbilityTestSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.role.RoleSnapshot;
import net.methanium.veiled.game.participant.player.GamePlayer;

class TurncoatTest {
    @Test
    void allTeamsReceiveTheSameSubmissionResponseButOnlyGoodQualifies() {
        for (String role : java.util.List.of("monk", "spy", "heretic")) {
            var session = ExpandedRoleTestSupport.session("turncoat", role, "soldier", "spy", "imp");
            SessionTestAccess.beginLaterNight(session, 0L);
            var turncoat = session.players().getFirst();
            var chosen = session.players().get(1);
            turncoat.role().memory().set(CoreMemoryKeys.TURNCOAT_TRIGGER_ROUND, session.round());
            var ability = ExpandedRoleTestSupport.ability(turncoat, "turncoat_choose");
            assertEquals(net.methanium.veiled.game.mechanics.action.intent.ActionOutcome.ACTOR_ONLY,
                session.actions().select(turncoat.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(chosen.id())));
            var choice = RoleAbilityTestSupport.resolve(session, turncoat, "turncoat_choose",
                new AbilityTarget.PlayerTarget(chosen.id()), null);
            assertTrue(choice.successful());
            applyMemoryEffects(turncoat, choice);
            boolean good = chosen.role().definition().team() == net.methanium.veiled.game.content.role.definition.Team.GOOD;
            assertEquals(good, turncoat.role().memory().get(CoreMemoryKeys.TURNCOAT_TARGET_QUALIFIED).orElseThrow());
            session.roles().transform(chosen.id(), session.content().role(good ? "spy" : "monk"));
            session.resolveEvent(event(session, chosen, executionTick(2)));
            assertEquals(good, turncoat.role().memory().get(CoreMemoryKeys.TURNCOAT_EXECUTION_QUALIFIED).orElse(false));
        }
    }

    @Test
    void evilExecutionArmsTheTurncoat() {
        var session = turncoatSession();
        var turncoat = session.players().getFirst();
        var imp = session.players().get(4);
        int roundBefore = session.round();

        var armed = RoleAbilityTestSupport.resolve(session, turncoat, "turncoat_arm",
            new AbilityTarget.NoTarget(), event(session, imp, executionTick(1)));
        applyMemoryEffects(turncoat, armed);

        assertEquals(roundBefore,
            turncoat.role().memory().get(CoreMemoryKeys.TURNCOAT_TRIGGER_ROUND).orElseThrow());
    }

    @Test
    void chosenPlayerExecutionQualifies() {
        var session = turncoatSession();
        var turncoat = session.players().getFirst();
        var imp = session.players().get(4);
        var chosen = session.players().get(1);

        var armed = RoleAbilityTestSupport.resolve(session, turncoat, "turncoat_arm",
            new AbilityTarget.NoTarget(), event(session, imp, executionTick(1)));
        applyMemoryEffects(turncoat, armed);
        var choice = RoleAbilityTestSupport.resolve(session, turncoat, "turncoat_choose",
            new AbilityTarget.PlayerTarget(chosen.id()), null);
        applyMemoryEffects(turncoat, choice);
        assertTrue(choice.successful());
        assertEquals(chosen.id(),
            turncoat.role().memory().get(CoreMemoryKeys.TURNCOAT_TARGET).orElseThrow());

        var qualified = RoleAbilityTestSupport.resolve(session, turncoat, "turncoat_execution_qualify",
            new AbilityTarget.NoTarget(), event(session, chosen, executionTick(2)));

        assertEquals(Boolean.TRUE,
            ((net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect.Set<?>) qualified.effects().roleMemoryEffects().getFirst()).value());
    }

    @Test
    void turncoatDeathInvalidatesItsCondition() {
        var session = turncoatSession();
        var turncoat = session.players().getFirst();
        var imp = session.players().get(4);
        var chosen = session.players().get(1);

        triggerExecution(session, imp, executionTick(1));
        ExpandedRoleTestSupport.resolve(session, 0, "turncoat_choose",
            new AbilityTarget.PlayerTarget(chosen.id()));
        turncoat.markDead();

        triggerExecution(session, chosen, executionTick(2));

        assertTrue(turncoat.role().memory().get(CoreMemoryKeys.TURNCOAT_EXECUTION_QUALIFIED).isEmpty());
    }

    private static net.methanium.veiled.game.session.state.GameSession turncoatSession() {
        return ExpandedRoleTestSupport.session("turncoat", "monk", "soldier", "spy", "imp");
    }

    @Test
    void revivalCannotRestoreAQualifiedTurncoatLife() {
        var session = ExpandedRoleTestSupport.session("turncoat", "monk", "soldier", "spy", "imp");
        var turncoat = session.players().getFirst();
        var chosen = session.players().get(1);
        var choice = RoleAbilityTestSupport.resolve(session, turncoat, "turncoat_choose",
            new AbilityTarget.PlayerTarget(chosen.id()), null);
        applyMemoryEffects(turncoat, choice);
        var rule = turncoat.role().definition().winRules().stream()
            .filter(value -> value.id().equals("turncoat_execution")).findFirst().orElseThrow();
        assertEquals(net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy.CANCEL_ON_DEATH,
            ExpandedRoleTestSupport.ability(turncoat, "turncoat_choose").definition().pendingDeathPolicy());
        var ability = ExpandedRoleTestSupport.ability(turncoat, "turncoat_choose");
        var intent = new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(turncoat.id(),
            ability.instanceId(), new AbilityTarget.PlayerTarget(chosen.id()));
        var locked = new net.methanium.veiled.game.mechanics.action.intent.LockedNightAction(turncoat.id(), ability,
            intent, null, session.round(), session.round(), turncoat.roleGeneration(), 0, null, null,
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(turncoat));
        assertTrue(session.nightDeferrals().valid(locked));
        turncoat.markDead();
        turncoat.revive();
        assertTrue(!session.nightDeferrals().valid(locked));
        session.resolveEvent(event(session, chosen, executionTick(2)));
        assertTrue(turncoat.role().memory().get(CoreMemoryKeys.TURNCOAT_EXECUTION_QUALIFIED).isEmpty());
        turncoat.role().memory().set(CoreMemoryKeys.TURNCOAT_EXECUTION_QUALIFIED, true);
        assertTrue(session.winConditions().evaluateDetailed(java.util.Set.of()).candidates().stream()
            .noneMatch(claim -> claim.ruleId().equals(rule.id())));
    }

    private static long executionTick(int tick) {
        return tick * 1000;
    }

    private static void triggerExecution(GameSession session, GamePlayer executed, long tick) {
        var turncoat = session.players().getFirst();
        session.executeTriggered(new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(turncoat.id(),
            ExpandedRoleTestSupport.ability(turncoat, "turncoat_execution_qualify").instanceId(),
            new AbilityTarget.NoTarget()), event(session, executed, tick));
        session.executeTriggered(new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(turncoat.id(),
            ExpandedRoleTestSupport.ability(turncoat, "turncoat_arm").instanceId(),
            new AbilityTarget.NoTarget()), event(session, executed, tick));
    }

    private static GameEvent.PlayerExecuted event(GameSession session, GamePlayer executed, long tick) {
        var role = executed.role().definition();
        var snapshot = new RoleSnapshot(role.id(), role.team(), role.archetype());
        return new GameEvent.PlayerExecuted(ExecutionRecord.successful(session.round(), tick,
            executed.id(), snapshot, 1L, null));
    }

    private static void applyMemoryEffects(GamePlayer player, net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution result) {
        for (var effect : result.effects().roleMemoryEffects()) {
            if (effect instanceof net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect.Set<?> set) {
                applyMemory(player, set);
            }
        }
    }

    private static <T> void applyMemory(GamePlayer player, net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect.Set<T> set) {
        player.role().memory().set(set.key(), set.value());
    }
}
