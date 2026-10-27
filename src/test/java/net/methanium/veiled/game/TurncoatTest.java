package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.history.RoleSnapshot;
import net.methanium.veiled.game.player.GamePlayer;

class TurncoatTest {
    @Test
    void allTeamsReceiveTheSameSubmissionResponseButOnlyGoodQualifies() {
        for (String role : java.util.List.of("monk", "spy", "heretic")) {
            var session = ExpandedRoleTestSupport.session("turncoat", role, "soldier", "spy", "imp");
            session.beginLaterNightForTesting(0L);
            var turncoat = session.players().getFirst();
            var chosen = session.players().get(1);
            turncoat.role().memory().set(CoreMemoryKeys.TURNCOAT_TRIGGER_ROUND, session.round());
            var ability = ExpandedRoleTestSupport.ability(turncoat, "turncoat_choose");
            assertEquals(net.methanium.veiled.game.action.ActionOutcome.ACTOR_ONLY,
                session.actions().select(turncoat.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(chosen.id())));
            var choice = RoleAbilityTestSupport.resolve(session, turncoat, "turncoat_choose",
                new AbilityTarget.PlayerTarget(chosen.id()), null);
            assertTrue(choice.successful());
            applyMemoryEffects(turncoat, choice);
            boolean good = chosen.role().definition().team() == net.methanium.veiled.game.role.Team.GOOD;
            assertEquals(good, turncoat.role().memory().get(CoreMemoryKeys.TURNCOAT_TARGET_QUALIFIED).orElseThrow());
            session.roles().transform(chosen.id(), session.content().role(good ? "spy" : "monk"));
            session.resolveEvent(event(session, chosen, executionTick(2)));
            assertEquals(good, turncoat.role().memory().get(CoreMemoryKeys.TURNCOAT_EXECUTION_QUALIFIED).orElse(false));
        }
    }

    @Test
    void evilExecutionArmsTheTurncoat() {
        var session = ExpandedRoleTestSupport.session("turncoat", "monk", "soldier", "spy", "imp");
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
        var session = ExpandedRoleTestSupport.session("turncoat", "monk", "soldier", "spy", "imp");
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
            ((net.methanium.veiled.game.action.RoleMemoryEffect.Set<?>) qualified.effects().roleMemoryEffects().getFirst()).value());
    }

    @Test
    void turncoatDeathInvalidatesItsCondition() {
        var session = ExpandedRoleTestSupport.session("turncoat", "monk", "soldier", "spy", "imp");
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

    private static long executionTick(int tick) {
        return tick * 1000;
    }

    private static void triggerExecution(GameSession session, GamePlayer executed, long tick) {
        var turncoat = session.players().getFirst();
        session.executeTriggered(new net.methanium.veiled.game.ability.AbilityIntent(turncoat.id(),
            ExpandedRoleTestSupport.ability(turncoat, "turncoat_execution_qualify").instanceId(),
            new AbilityTarget.NoTarget()), event(session, executed, tick));
        session.executeTriggered(new net.methanium.veiled.game.ability.AbilityIntent(turncoat.id(),
            ExpandedRoleTestSupport.ability(turncoat, "turncoat_arm").instanceId(),
            new AbilityTarget.NoTarget()), event(session, executed, tick));
    }

    private static GameEvent.PlayerExecuted event(GameSession session, GamePlayer executed, long tick) {
        var role = executed.role().definition();
        var snapshot = new RoleSnapshot(role.id(), role.team(), role.archetype());
        return new GameEvent.PlayerExecuted(ExecutionRecord.successful(session.round(), tick,
            executed.id(), snapshot, 1L, null));
    }

    private static void applyMemoryEffects(GamePlayer player, net.methanium.veiled.game.action.AbilityResolution result) {
        for (var effect : result.effects().roleMemoryEffects()) {
            if (effect instanceof net.methanium.veiled.game.action.RoleMemoryEffect.Set<?> set) {
                applyMemory(player, set);
            }
        }
    }

    private static <T> void applyMemory(GamePlayer player, net.methanium.veiled.game.action.RoleMemoryEffect.Set<T> set) {
        player.role().memory().set(set.key(), set.value());
    }
}
