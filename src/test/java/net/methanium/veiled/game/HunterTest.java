package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTargetValidator;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

class HunterTest {
    @Test
    void hunterTargetsUseActualTeamAndLivingStatus() {
        var session = ExpandedRoleTestSupport.session("hunter", "spy", "imp", "recluse", "monk");
        for (int index = 0; index < session.players().size(); index++) {
            var player = session.players().get(index);
            assertEquals(index >= 3, validHunterTarget(session,
                new AbilityTarget.PlayerRoleGuessTarget(player.id(), player.role().definition().id())));
        }
        var monk = session.players().get(4);
        monk.markDead();
        assertFalse(validHunterTarget(session, new AbilityTarget.PlayerRoleGuessTarget(monk.id(), "monk")));
    }

    @Test
    void hunterExclusionsRefreshAfterTeamChanges() {
        var session = ExpandedRoleTestSupport.session("hunter", "spy", "recluse", "imp", "monk");
        var spec = hunterSpec(session);
        assertEquals(java.util.Set.of(session.players().get(1).id(), session.players().get(3).id()),
            java.util.Set.copyOf(spec.excludedPlayers()));
        assertTrue(spec.exclusions().stream().allMatch(exclusion ->
            exclusion.reasonTranslationKey().equals("tooltip.veiled.target.hunter_ally")));
        var recluse = session.players().get(2);
        session.roles().transform(recluse.id(), session.content().role("spy"));
        assertTrue(hunterSpec(session).excludedPlayers().contains(recluse.id()));
        assertFalse(validHunterTarget(session, new AbilityTarget.PlayerRoleGuessTarget(recluse.id(), "recluse")));
    }

    @Test
    void hunterRequiresAChoiceOnlyWhenALegalTargetExists() {
        var session = ExpandedRoleTestSupport.session("hunter", "monk", "spy", "imp");
        var hunter = session.players().getFirst();
        var ability = ExpandedRoleTestSupport.ability(hunter, "hunter_guess");
        assertTrue(AbilityTargetValidator.hasLegalTarget(session, hunter, ability, hunterSpec(session)));
        session.players().get(1).markDead();
        assertFalse(AbilityTargetValidator.hasLegalTarget(session, hunter, ability, hunterSpec(session)));
    }

    @Test
    void nightSelectionRejectsEvilTargetsAndAcceptsRecluse() {
        var session = ExpandedRoleTestSupport.session("hunter", "recluse", "spy", "imp", "monk");
        session.beginLaterNightForTesting(0L);
        var hunter = session.players().getFirst();
        var ability = ExpandedRoleTestSupport.ability(hunter, "hunter_guess");
        var spy = session.players().get(2);
        var error = org.junit.jupiter.api.Assertions.assertThrows(
            net.methanium.veiled.server.GameRuleException.class, () -> session.actions().select(
                hunter.id(), ability.instanceId(), new AbilityTarget.PlayerRoleGuessTarget(spy.id(), "monk")));
        assertEquals("INVALID_TARGET", error.getMessage());
        var guess = new AbilityTarget.PlayerRoleGuessTarget(session.players().get(1).id(), "recluse");
        session.actions().select(hunter.id(), ability.instanceId(), guess);
        assertEquals(guess, session.actions().selectedTarget(hunter.id(), ability.instanceId()));
    }

    @Test
    void nightResolvesWithoutRequiringAnImpossibleHunterChoice() {
        var session = ExpandedRoleTestSupport.session("hunter", "monk", "spy", "imp");
        var hunter = session.players().getFirst();
        var ability = ExpandedRoleTestSupport.ability(hunter, "hunter_guess");
        // Isolate the Hunter's required decision from other night abilities.
        session.players().stream().skip(1).forEach(player -> player.abilities().clear());
        session.beginLaterNightForTesting(0L);
        assertFalse(session.actions().allNightDecisionsResolved());
        session.players().get(1).markDead();
        assertEquals(net.methanium.veiled.game.action.NightDecisionState.NOT_APPLICABLE,
            session.actions().nightDecisionState(hunter, ability));
        assertTrue(session.actions().allNightDecisionsResolved());
        session.tick(6L);
        assertEquals(MatchPhase.GAME_END, session.phase());
    }

    @Test
    void pendingGuessFailsWhenTargetBecomesEvil() {
        var session = ExpandedRoleTestSupport.session("hunter", "monk", "spy", "imp");
        session.advanceRound();
        var target = session.players().get(1);
        var guess = new AbilityTarget.PlayerRoleGuessTarget(target.id(), "spy");
        assertTrue(validHunterTarget(session, guess));
        session.roles().transform(target.id(), session.content().role("spy"));
        var result = ExpandedRoleTestSupport.resolve(session, 0, "hunter_guess", guess);
        assertFalse(result.successful());
        assertTrue(result.effects().matchMemoryEffects().isEmpty());
        assertTrue(result.effects().lethalAttempts().isEmpty());
    }

    @Test
    void recluseRetainsSelfAndEvilRegistrationsEvenAfterDeath() {
        var session = ExpandedRoleTestSupport.session("hunter", "recluse", "monk", "spy", "imp");
        var hunter = session.players().getFirst();
        var recluse = session.players().get(1);
        for (boolean dead : java.util.List.of(false, true)) {
            if (dead) recluse.markDead();
            var possibilities = session.registration().beginQuery(hunter.id()).possibilities(recluse.id());
            assertTrue(possibilities.stream().anyMatch(identity -> identity.roleId().equals("recluse")
                && identity.team() == Team.GOOD && identity.archetype() == RoleArchetype.BURDENER));
            for (var archetype : java.util.List.of(RoleArchetype.ACCOMPLICE, RoleArchetype.INSTIGATOR))
                assertTrue(possibilities.stream().anyMatch(identity -> identity.team() == Team.BAD
                    && identity.archetype() == archetype));
        }
    }

    @Test
    void recluseGuessUsesOneIndependentRandomRegistration() {
        // Fixed master seeds select the true identity and Imp respectively from this public pool.
        for (String guess : java.util.List.of("recluse", "imp")) {
            assertRecluseGuess(6L, "recluse", guess);
            assertRecluseGuess(19L, "imp", guess);
        }
    }

    private static void assertRecluseGuess(long seed, String registration, String guess) {
        net.methanium.veiled.game.core.CoreContent.initialize();
        var session = TestSessionFactory.createConfiguredRoles(seed, TestSessionFactory.fastConfig().build(),
            java.util.Set.of(), "hunter", "recluse", "monk", "spy", "imp");
        for (var player : session.players()) ExpandedRoleTestSupport.assign(session, player, player.role().definition());
        session.beginLaterNightForTesting(0L);
        var recluse = session.players().get(1);
        var result = ExpandedRoleTestSupport.resolve(session, 0, "hunter_guess",
            new AbilityTarget.PlayerRoleGuessTarget(recluse.id(), guess));
        assertTrue(result.successful());
        assertEquals(registration.equals(guess) ? 1 : 0, result.effects().matchMemoryEffects().size());
        assertEquals(registration.equals(guess) ? 1 : 0, result.effects().lethalAttempts().size());
    }

    private static TargetSpec hunterSpec(GameSession session) {
        var hunter = session.players().getFirst();
        var ability = ExpandedRoleTestSupport.ability(hunter, "hunter_guess");
        return ability.definition().effectiveTargetSpec(new TargetSpecContext(session, hunter, ability));
    }

    private static boolean validHunterTarget(GameSession session, AbilityTarget target) {
        var hunter = session.players().getFirst();
        return AbilityTargetValidator.valid(session, hunter,
            ExpandedRoleTestSupport.ability(hunter, "hunter_guess"), hunterSpec(session), target);
    }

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
        var trophy = (net.methanium.veiled.game.action.MatchMemoryEffect.Increment)
            result.effects().matchMemoryEffects().getFirst();
        assertEquals(CoreMemoryKeys.HUNTER_TROPHIES, trophy.key());
        assertEquals(1, trophy.amount());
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
