package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.SeatDirection;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.ability.AbilityTarget;

class ScytheTest {
    @Test
    void successorStartsWithoutPreviousScytheRoute() {
        var session = ExpandedRoleTestSupport.session("scythe", "scarlet_woman", "monk", "soldier", "spy", "imp");
        var successor = session.players().get(1);
        successor.role().memory().set(CoreMemoryKeys.SCYTHE_ROUTE,
            new net.methanium.veiled.game.core.ScytheRoute(session.players().get(2).id(), SeatDirection.CLOCKWISE));
        session.roles().transform(successor.id(), session.content().role("scythe"));
        assertTrue(successor.role().memory().get(CoreMemoryKeys.SCYTHE_ROUTE).isEmpty());
    }

    @Test
    void anchorRecordsPlayerAndDirectionAndAttacks() {
        var session = ExpandedRoleTestSupport.session("scythe", "monk", "soldier", "spy", "imp");

        var result = RoleAbilityTestSupport.resolve(session, session.players().getFirst(), "scythe_anchor",
            new AbilityTarget.PlayerDirectionTarget(session.players().get(1).id(), SeatDirection.CLOCKWISE), null);

        assertTrue(result.successful());
        var route = (net.methanium.veiled.game.core.ScytheRoute) ((net.methanium.veiled.game.action.RoleMemoryEffect.Set<?>) result.effects().roleMemoryEffects().getFirst()).value();
        assertEquals(session.players().get(1).id(), route.cursor());
        assertEquals(SeatDirection.CLOCKWISE, route.direction());
        assertEquals(1, result.effects().lethalAttempts().size());
        assertEquals(session.players().get(1).id(), result.effects().lethalAttempts().getFirst().target());
        assertEquals("scythe_attack", result.effects().lethalAttempts().getFirst().abilityId());
    }

    @Test
    void laterNightsAdvanceToNextLivingSeat() {
        var session = ExpandedRoleTestSupport.session("scythe", "monk", "soldier", "spy", "imp");
        var actor = session.players().getFirst();
        var anchor = RoleAbilityTestSupport.resolve(session, actor, "scythe_anchor",
            new AbilityTarget.PlayerDirectionTarget(session.players().get(1).id(), SeatDirection.CLOCKWISE), null);
        actor.role().memory().set(CoreMemoryKeys.SCYTHE_ROUTE,
            (net.methanium.veiled.game.core.ScytheRoute) ((net.methanium.veiled.game.action.RoleMemoryEffect.Set<?>) anchor.effects().roleMemoryEffects().getFirst()).value());
        session.advanceRound();

        var result = RoleAbilityTestSupport.resolve(session, actor, "scythe_step", new AbilityTarget.NoTarget(),
            new GameEvent.NightStep(1, net.methanium.veiled.game.ability.ResolutionStep.PROTECTION_AND_LETHAL));

        assertTrue(result.successful());
        var route = (net.methanium.veiled.game.core.ScytheRoute) ((net.methanium.veiled.game.action.RoleMemoryEffect.Set<?>) result.effects().roleMemoryEffects().getFirst()).value();
        assertEquals(session.players().get(2).id(), route.cursor());
        assertEquals(1, result.effects().lethalAttempts().size());
        assertEquals(session.players().get(2).id(), result.effects().lethalAttempts().getFirst().target());
    }

    @Test
    void deadPlayersAreSkipped() {
        var session = ExpandedRoleTestSupport.session("scythe", "monk", "soldier", "spy", "imp");
        var actor = session.players().getFirst();
        var anchor = RoleAbilityTestSupport.resolve(session, actor, "scythe_anchor",
            new AbilityTarget.PlayerDirectionTarget(session.players().get(1).id(), SeatDirection.CLOCKWISE), null);
        actor.role().memory().set(CoreMemoryKeys.SCYTHE_ROUTE,
            (net.methanium.veiled.game.core.ScytheRoute) ((net.methanium.veiled.game.action.RoleMemoryEffect.Set<?>) anchor.effects().roleMemoryEffects().getFirst()).value());
        session.players().get(2).markDead();
        session.advanceRound();

        var result = RoleAbilityTestSupport.resolve(session, actor, "scythe_step", new AbilityTarget.NoTarget(),
            new GameEvent.NightStep(1, net.methanium.veiled.game.ability.ResolutionStep.PROTECTION_AND_LETHAL));

        assertTrue(result.successful());
        var route = (net.methanium.veiled.game.core.ScytheRoute) ((net.methanium.veiled.game.action.RoleMemoryEffect.Set<?>) result.effects().roleMemoryEffects().getFirst()).value();
        assertEquals(session.players().get(3).id(), route.cursor());
        assertEquals(session.players().get(3).id(), result.effects().lethalAttempts().getFirst().target());
    }

    @Test
    void counterclockwiseRouteMovesBackwards() {
        var session = ExpandedRoleTestSupport.session("scythe", "monk", "soldier", "spy", "imp");
        var actor = session.players().getFirst();
        var anchor = RoleAbilityTestSupport.resolve(session, actor, "scythe_anchor",
            new AbilityTarget.PlayerDirectionTarget(session.players().get(1).id(), SeatDirection.COUNTERCLOCKWISE), null);
        actor.role().memory().set(CoreMemoryKeys.SCYTHE_ROUTE,
            (net.methanium.veiled.game.core.ScytheRoute) ((net.methanium.veiled.game.action.RoleMemoryEffect.Set<?>) anchor.effects().roleMemoryEffects().getFirst()).value());
        session.advanceRound();

        var result = RoleAbilityTestSupport.resolve(session, actor, "scythe_step", new AbilityTarget.NoTarget(),
            new GameEvent.NightStep(1, net.methanium.veiled.game.ability.ResolutionStep.PROTECTION_AND_LETHAL));

        assertTrue(result.successful());
        assertEquals(session.players().getLast().id(), result.effects().lethalAttempts().getFirst().target());
        var route = (net.methanium.veiled.game.core.ScytheRoute) ((net.methanium.veiled.game.action.RoleMemoryEffect.Set<?>)
            result.effects().roleMemoryEffects().getFirst()).value();
        assertEquals(session.players().getLast().id(), route.cursor());
    }

    @Test
    void soleLivingScytheDoesNotAttackItself() {
        var session = ExpandedRoleTestSupport.session("scythe", "monk", "soldier", "spy", "imp");
        var scythe = session.players().getFirst();
        scythe.role().memory().set(CoreMemoryKeys.SCYTHE_ROUTE,
            new net.methanium.veiled.game.core.ScytheRoute(session.players().get(1).id(), SeatDirection.CLOCKWISE));
        session.players().stream().filter(player -> player != scythe).forEach(player -> player.markDead());
        session.advanceRound();
        var result = RoleAbilityTestSupport.resolve(session, scythe, "scythe_step", new AbilityTarget.NoTarget(),
            new GameEvent.NightStep(session.round(), net.methanium.veiled.game.ability.ResolutionStep.PROTECTION_AND_LETHAL));
        assertTrue(result.successful());
        assertTrue(result.effects().lethalAttempts().isEmpty());
    }
}
