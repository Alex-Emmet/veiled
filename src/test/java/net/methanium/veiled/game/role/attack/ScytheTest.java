package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.RoleAbilityTestSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.target.SeatDirection;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

class ScytheTest {
    @Test
    void successorStartsWithoutPreviousScytheRoute() {
        var session = ExpandedRoleTestSupport.session("scythe", "scarlet_woman", "monk", "soldier", "spy", "imp");
        var successor = session.players().get(1);
        successor.role().memory().set(CoreMemoryKeys.SCYTHE_ROUTE,
            new net.methanium.veiled.game.content.core.roles.state.ScytheRoute(session.players().get(2).id(), SeatDirection.CLOCKWISE));
        session.roles().transform(successor.id(), session.content().role("scythe"));
        assertTrue(successor.role().memory().get(CoreMemoryKeys.SCYTHE_ROUTE).isEmpty());
    }

    @Test
    void anchorRecordsPlayerAndDirectionAndAttacks() {
        var session = ExpandedRoleTestSupport.session("scythe", "monk", "soldier", "spy", "imp");

        var result = RoleAbilityTestSupport.resolve(session, session.players().getFirst(), "scythe_anchor",
            new AbilityTarget.PlayerDirectionTarget(session.players().get(1).id(), SeatDirection.CLOCKWISE), null);

        assertTrue(result.successful());
        var route = route(result);
        assertEquals(session.players().get(1).id(), route.cursor());
        assertEquals(SeatDirection.CLOCKWISE, route.direction());
        assertEquals(1, result.effects().lethalAttempts().size());
        assertEquals(session.players().get(1).id(), result.effects().lethalAttempts().getFirst().target());
        assertEquals("scythe_attack", result.effects().lethalAttempts().getFirst().abilityId());
    }

    @Test
    void laterNightsAdvanceToNextLivingSeat() {
        var fixture = anchored(SeatDirection.CLOCKWISE);
        var session = fixture.session();
        var actor = fixture.actor();
        SessionTestAccess.advanceRound(session);

        var result = RoleAbilityTestSupport.resolve(session, actor, "scythe_step", new AbilityTarget.NoTarget(),
            new GameEvent.NightStep(1, net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep.PROTECTION_AND_LETHAL));

        assertTrue(result.successful());
        var route = route(result);
        assertEquals(session.players().get(2).id(), route.cursor());
        assertEquals(1, result.effects().lethalAttempts().size());
        assertEquals(session.players().get(2).id(), result.effects().lethalAttempts().getFirst().target());
    }

    @Test
    void deadPlayersAreSkipped() {
        var fixture = anchored(SeatDirection.CLOCKWISE);
        var session = fixture.session();
        var actor = fixture.actor();
        session.players().get(2).markDead();
        SessionTestAccess.advanceRound(session);

        var result = RoleAbilityTestSupport.resolve(session, actor, "scythe_step", new AbilityTarget.NoTarget(),
            new GameEvent.NightStep(1, net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep.PROTECTION_AND_LETHAL));

        assertTrue(result.successful());
        var route = route(result);
        assertEquals(session.players().get(3).id(), route.cursor());
        assertEquals(session.players().get(3).id(), result.effects().lethalAttempts().getFirst().target());
    }

    @Test
    void counterclockwiseRouteMovesBackwards() {
        var fixture = anchored(SeatDirection.COUNTERCLOCKWISE);
        var session = fixture.session();
        var actor = fixture.actor();
        SessionTestAccess.advanceRound(session);

        var result = RoleAbilityTestSupport.resolve(session, actor, "scythe_step", new AbilityTarget.NoTarget(),
            new GameEvent.NightStep(1, net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep.PROTECTION_AND_LETHAL));

        assertTrue(result.successful());
        assertEquals(session.players().getLast().id(), result.effects().lethalAttempts().getFirst().target());
        var route = route(result);
        assertEquals(session.players().getLast().id(), route.cursor());
    }

    @Test
    void soleLivingScytheDoesNotAttackItself() {
        var session = ExpandedRoleTestSupport.session("scythe", "monk", "soldier", "spy", "imp");
        var scythe = session.players().getFirst();
        scythe.role().memory().set(CoreMemoryKeys.SCYTHE_ROUTE,
            new net.methanium.veiled.game.content.core.roles.state.ScytheRoute(session.players().get(1).id(), SeatDirection.CLOCKWISE));
        session.players().stream().filter(player -> player != scythe).forEach(player -> player.markDead());
        SessionTestAccess.advanceRound(session);
        var result = RoleAbilityTestSupport.resolve(session, scythe, "scythe_step", new AbilityTarget.NoTarget(),
            new GameEvent.NightStep(session.round(), net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep.PROTECTION_AND_LETHAL));
        assertTrue(result.successful());
        assertTrue(result.effects().lethalAttempts().isEmpty());
    }
    private record Fixture(net.methanium.veiled.game.session.state.GameSession session,
            net.methanium.veiled.game.participant.player.GamePlayer actor) {}

    private static Fixture anchored(SeatDirection direction) {
        var session = ExpandedRoleTestSupport.session("scythe", "monk", "soldier", "spy", "imp");
        var actor = session.players().getFirst();
        var anchor = RoleAbilityTestSupport.resolve(session, actor, "scythe_anchor",
            new AbilityTarget.PlayerDirectionTarget(session.players().get(1).id(), direction), null);
        actor.role().memory().set(CoreMemoryKeys.SCYTHE_ROUTE, route(anchor));
        return new Fixture(session, actor);
    }

    private static net.methanium.veiled.game.content.core.roles.state.ScytheRoute route(
            net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution result) {
        return (net.methanium.veiled.game.content.core.roles.state.ScytheRoute)
            ((net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect.Set<?>) result.effects().roleMemoryEffects().getFirst()).value();
    }

}
