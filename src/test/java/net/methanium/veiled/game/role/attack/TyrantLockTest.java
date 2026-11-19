package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;

import net.methanium.veiled.game.session.error.GameRuleException;

import static org.junit.jupiter.api.Assertions.*;
import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;
import static net.methanium.veiled.game.fixtures.TestSessionFactory.recordSuccessfulExecution;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.session.state.SessionTestAccess;

class TyrantLockTest {
    @Test void tyrantAllowsDistinctTwoTargetsOnlyWithoutSuccessfulExecution() {
        var session = session("tyrant", "monk", "soldier", "poisoner");
        SessionTestAccess.beginLaterNight(session, 0);
        var tyrant = session.players().getFirst();
        var attack = ability(tyrant, "tyrant_kill");
        assertDoesNotThrow(() -> session.actions().select(tyrant.id(), attack.instanceId(), pair(session, 1, 2)));
        assertEquals(2, resolve(session, 0, "tyrant_kill", pair(session, 1, 2)).effects().lethalAttempts().size());
        assertEquals("INVALID_TARGET", assertThrows(net.methanium.veiled.game.session.error.GameRuleException.class,
            () -> session.actions().select(tyrant.id(), attack.instanceId(), pair(session, 1, 1))).code());
        recordSuccessfulExecution(session, 3, 1, 9);
        assertEquals("INVALID_TARGET", assertThrows(net.methanium.veiled.game.session.error.GameRuleException.class,
            () -> session.actions().select(tyrant.id(), attack.instanceId(), pair(session, 1, 2))).code());
    }

    @Test void lockedTyrantSkipsDeadTargetsWithoutCancellingSurvivors() {
        for (boolean bothDead : List.of(false, true)) {
            var fixture = lockedTyrant();
            var session = fixture.session();
            var selected = fixture.selected();
            session.players().get(1).markDead();
            if (bothDead) session.players().get(2).markDead();
            var result = resolve(session, 0, "tyrant_kill", selected);
            assertTrue(result.successful());
            assertEquals(bothDead ? List.of() : List.of(session.players().get(2).id()),
                result.effects().lethalAttempts().stream().map(LethalAttempt::target).toList());
        }
    }

    @Test void tyrantDeathBeforeLockRejectsSelection() {
        var session = session("tyrant", "monk", "soldier", "poisoner");
        SessionTestAccess.beginLaterNight(session, 0);
        var tyrant = session.players().getFirst();
        var attack = ability(tyrant, "tyrant_kill");
        session.actions().select(tyrant.id(), attack.instanceId(), pair(session, 1, 2));
        tyrant.markDead();
        session.actions().forceResolveNightDecisions();
        assertFalse(NightAdmissionTestAccess.lockAllAndSnapshot(session).containsKey(attack.instanceId()));
    }

    @Test void lockedTyrantAttackSurvivesOwnerDeath() {
        var fixture = lockedTyrant();
        var session = fixture.session();
        var selected = fixture.selected();
        session.players().getFirst().markDead();
        var result = resolve(session, 0, "tyrant_kill", selected);
        assertTrue(result.successful());
        assertEquals(List.of(session.players().get(1).id(), session.players().get(2).id()),
            result.effects().lethalAttempts().stream().map(LethalAttempt::target).toList());
    }

    private record LockedTyrantFixture(net.methanium.veiled.game.session.state.GameSession session,
            net.methanium.veiled.game.mechanics.ability.target.AbilityTarget selected) {}

    private static LockedTyrantFixture lockedTyrant() {
        var session = session("tyrant", "monk", "soldier", "poisoner");
        SessionTestAccess.beginLaterNight(session, 0);
        var tyrant = session.players().getFirst();
        var attack = ability(tyrant, "tyrant_kill");
        var selected = pair(session, 1, 2);
        session.actions().select(tyrant.id(), attack.instanceId(), selected);
        session.actions().forceResolveNightDecisions();
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        return new LockedTyrantFixture(session, selected);
    }


}
