package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.core.CoreMemoryKeys;

class HunterTest {
    @Test
    void successorInheritsHunterTrophies() {
        var session = ExpandedRoleTestSupport.session("hunter", "scarlet_woman", "monk", "soldier", "spy", "imp");
        session.memory().set(CoreMemoryKeys.HUNTER_TROPHIES, 2);
        var successor = session.players().get(1);
        session.roles().transform(successor.id(), session.content().role("hunter"));
        assertEquals(2, session.memory().get(CoreMemoryKeys.HUNTER_TROPHIES).orElseThrow());
    }

    @Test
    void correctRegistrationGuessEarnsTrophyAndAttacks() {
        var session = ExpandedRoleTestSupport.session("hunter", "monk", "soldier", "spy", "imp");
        session.advanceRound();

        var result = RoleAbilityTestSupport.resolve(session, session.players().getFirst(), "hunter_guess",
            new AbilityTarget.PlayerRoleGuessTarget(session.players().get(1).id(), "monk"), null);

        assertTrue(result.successful());
        assertEquals(1, result.effects().matchMemoryEffects().size());
        var trophy = result.effects().matchMemoryEffects().getFirst();
        assertEquals(CoreMemoryKeys.HUNTER_TROPHIES, trophy.key());
        assertEquals(1, trophy.value());
        assertEquals(1, result.effects().lethalAttempts().size());
        assertEquals(session.players().get(1).id(), result.effects().lethalAttempts().getFirst().target());
        assertEquals("hunter_guess", result.effects().lethalAttempts().getFirst().abilityId());
    }

    @Test
    void wrongRegistrationGuessDoesNeither() {
        var session = ExpandedRoleTestSupport.session("hunter", "monk", "soldier", "spy", "imp");
        session.advanceRound();

        var result = RoleAbilityTestSupport.resolve(session, session.players().getFirst(), "hunter_guess",
            new AbilityTarget.PlayerRoleGuessTarget(session.players().get(1).id(), "soldier"), null);

        assertTrue(result.successful());
        assertTrue(result.effects().matchMemoryEffects().isEmpty());
        assertTrue(result.effects().lethalAttempts().isEmpty());
    }

    @Test
    void protectedHunterTargetKeepsTrophyAndSurvives() {
        var session = ExpandedRoleTestSupport.session("hunter", "monk", "soldier", "spy", "imp");
        var hunter = session.players().getFirst();
        var target = session.players().get(1);
        session.advanceRound();
        var result = RoleAbilityTestSupport.resolve(session, hunter, "hunter_guess",
            new AbilityTarget.PlayerRoleGuessTarget(target.id(), "monk"), null);
        result.effects().protect(new net.methanium.veiled.game.action.ProtectionEffect(
            session.players().get(2).id(), target.id(), "test_protection"));

        new net.methanium.veiled.game.action.EffectResolver(session)
            .apply(java.util.List.of(result), net.methanium.veiled.game.DeathCause.NIGHT_KILL);

        assertTrue(target.alive());
        assertEquals(1, session.memory().get(CoreMemoryKeys.HUNTER_TROPHIES).orElseThrow());
    }

}
