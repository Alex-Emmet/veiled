package net.methanium.veiled.game;

import static net.methanium.veiled.game.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.action.*;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.death.*;
import net.methanium.veiled.game.role.*;

class FangGuTest {
    @Test
    void fullNightJumpReplacesOnlyFangGuContribution() {
        for (boolean independentAttack : List.of(false, true)) {
            var session = session("fang_gu", "butler", "assassin", "chef", "soldier");
            session.beginLaterNightForTesting(0);
            var predecessor = session.players().getFirst();
            var successor = session.players().get(1);
            session.actions().select(predecessor.id(), ability(predecessor, "fang_gu_kill").instanceId(), target(session, 1));
            if (independentAttack) {
                var assassin = session.players().get(2);
                session.actions().select(assassin.id(), ability(assassin, "assassin_kill").instanceId(), target(session, 1));
            }
            session.forceCloseNightSelection();
            var intents = session.actions().lockAllAndSnapshot();
            new NightResolver(session, new AbilityExecutor(session), session.effects()).resolve(intents);
            assertFalse(predecessor.alive());
            assertEquals(!independentAttack, successor.alive());
            assertEquals("fang_gu", successor.role().definition().id());
            assertTrue(successor.role().memory().getOrDefault(CoreMemoryKeys.FANG_GU_LINEAGE_SPENT, false));
            assertEquals(1, session.ledger().timeline().stream().filter(fact -> fact.value() instanceof
                net.methanium.veiled.game.history.LethalReplacementRecord).count());
            if (independentAttack) assertEquals("assassin_kill", session.ledger().latestDeath(successor.id())
                .orElseThrow().sources().getFirst().abilityId());
        }
    }

    @Test
    void evaluatingReplacementDoesNotMutateLedgerOrRoleState() {
        var session = session("fang_gu", "butler", "monk", "chef", "poisoner");
        var owner = session.players().getFirst();
        var victim = session.players().get(1);
        var attempt = new LethalAttempt(owner.id(), victim.id(), "fang_gu_kill", AttackKind.DEMON_NIGHT_KILL,
            LethalPolicy.NORMAL).withSourceRole(new LethalAttempt.SourceRole("fang_gu", Team.BAD, RoleArchetype.INSTIGATOR));
        var request = new DeathRequest(victim.id(), DeathCause.NIGHT_KILL, List.of(), true, List.of(attempt));
        var rule = owner.role().definition().lethalReplacements().getFirst().modifier();
        var timeline = session.ledger().timeline();
        var replacement = rule.resolve(new LethalReplacementContext(session, owner, owner.role()), request);
        assertEquals(timeline, session.ledger().timeline());
        assertEquals("butler", victim.role().definition().id());
        assertTrue(owner.alive());
        assertFalse(owner.role().memory().getOrDefault(CoreMemoryKeys.FANG_GU_LINEAGE_SPENT, false));
        assertEquals(2, replacement.causalFacts().size());
        assertEquals(replacement, rule.resolve(new LethalReplacementContext(session, owner, owner.role()), request));
    }

    @Test
    void rosterAddsOneBurdenerAndRemovesOneVillager() {
        var session = session("fang_gu", "butler", "monk", "chef", "poisoner");
        assertEquals(new RosterCounts(2, 2, 1, 1), session.content().role("fang_gu").rosterModifier()
            .modify(new RosterCounts(3, 1, 1, 1)));
        assertEquals("instigator_safe_claims", session.content().role("fang_gu").abilityIds().getFirst());
    }

    @Test
    void finalLethalJumpTransformsTargetAndKillsPredecessorUnstoppably() {
        var session = session("fang_gu", "butler", "monk", "chef", "poisoner");
        var old = session.players().getFirst();
        var victim = session.players().get(1);
        var effects = new ResolutionAccumulator();
        effects.lethal(new LethalAttempt(old.id(), victim.id(), "fang_gu_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
        effects.protect(new ProtectionEffect(session.players().get(2).id(), old.id(), "monk_protect",
            net.methanium.veiled.game.death.LethalAttackScope.ANY));
        apply(session, effects);
        assertFalse(old.alive());
        assertTrue(victim.alive());
        assertEquals("fang_gu", old.role().definition().id());
        assertEquals("fang_gu", victim.role().definition().id());
        assertTrue(old.role().memory().getOrDefault(CoreMemoryKeys.FANG_GU_LINEAGE_SPENT, false));
        assertTrue(victim.role().memory().getOrDefault(CoreMemoryKeys.FANG_GU_LINEAGE_SPENT, false));
        assertEquals("fang_gu_succession", session.ledger().deaths().getLast().sources().getFirst().abilityId());
        assertTrue(session.ledger().timeline().stream().anyMatch(fact -> fact.value() instanceof net.methanium.veiled.game.history.LethalReplacementRecord));
        var succession = session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(net.methanium.veiled.game.history.SuccessionRecord.class::isInstance)
            .map(net.methanium.veiled.game.history.SuccessionRecord.class::cast).findFirst().orElseThrow();
        assertEquals(old.id(), succession.predecessor().player());
        assertEquals("butler", succession.successorBefore().actualRoleId());
        assertEquals("fang_gu", succession.successorAfter().actualRoleId());
        assertEquals(old.id(), succession.triggeringDeath().victim());
        var evidence = session.ledger().timeline().stream().filter(fact -> succession.evidenceFactIds().contains(fact.id()))
            .map(fact -> fact.value()).toList();
        assertTrue(evidence.stream().anyMatch(LethalAttempt.class::isInstance));
        assertTrue(evidence.stream().anyMatch(net.methanium.veiled.game.history.LethalReplacementRecord.class::isInstance));
        assertTrue(evidence.contains(succession.triggeringDeath()));
        session.life().revive(old.id());
        session.advanceRound();
        assertTrue(old.alive());
        assertFalse(resolve(session, 0, "fang_gu_kill", target(session, 2)).effects().lethalAttempts().isEmpty());
        var nextVictim = session.players().get(2);
        session.roles().transform(nextVictim.id(), RoleRegistry.get("snitch"));
        var next = resolve(session, 1, "fang_gu_kill", target(session, 2));
        session.effects().apply(List.of(next), DeathCause.NIGHT_KILL);
        assertFalse(nextVictim.alive());
        assertTrue(victim.alive());
        assertEquals("snitch", nextVictim.role().definition().id());
    }

    @Test
    void protectionAndImmunityPreventJumpAndDoNotSpendLineage() {
        for (boolean immunity : List.of(true, false)) {
            var session = session("fang_gu", "butler", "monk", "chef", "poisoner");
            var old = session.players().getFirst();
            var victim = session.players().get(1);
            if (immunity) {
                var role = victim.role().definition();
                assign(session, victim, new RoleDefinition(role.id(), role.text(), role.team(), role.archetype(), role.abilityIds(),
                    RosterModifiers.NONE, List.of(), List.of(), List.of(),
                    List.of(RoleModifierBinding.aliveOnly("test_immunity", (context, attempt) -> true)), role.scores(), RoleSetupHooks.NONE, List.of(), List.of()));
            }
            var effects = new ResolutionAccumulator();
            effects.lethal(new LethalAttempt(old.id(), victim.id(), "fang_gu_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
            if (!immunity) effects.protect(new ProtectionEffect(session.players().get(2).id(), victim.id(), "monk_protect"));
            apply(session, effects);
            assertTrue(old.alive());
            assertTrue(victim.alive());
            assertFalse(old.role().memory().getOrDefault(CoreMemoryKeys.FANG_GU_LINEAGE_SPENT, false));
            assertTrue(session.ledger().timeline().stream().noneMatch(fact -> fact.value() instanceof
                net.methanium.veiled.game.history.SuccessionRecord));
        }
    }

    @Test
    void jumpUsesFinalRedirectedVictimAndActualArchetype() {
        var session = session("fang_gu", "monk", "butler", "chef", "poisoner");
        var target = session.players().get(1);
        var redirected = session.players().get(2);
        var original = target.role().definition();
        assign(session, target, new RoleDefinition(original.id(), original.text(), Team.GOOD, RoleArchetype.VILLAGER,
            original.abilityIds(), RosterModifiers.NONE, List.of(),
             List.of(RoleModifierBinding.aliveOnly("test_redirect", (context, request) -> new DeathInterception.Redirected(
                new DeathRequest(redirected.id(), request.cause(), request.sources(), request.replaceable(), request.attempts())))),
            List.of(), List.of(), original.scores(), RoleSetupHooks.NONE, List.of(), List.of()));
        var effects = new ResolutionAccumulator();
        effects.lethal(new LethalAttempt(session.players().getFirst().id(), target.id(), "fang_gu_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
        apply(session, effects);
        assertTrue(target.alive());
        assertTrue(redirected.alive());
        assertEquals("fang_gu", redirected.role().definition().id());
        var registered = session("fang_gu", "monk", "chef", "soldier", "poisoner");
        var villager = registered.players().get(1);
        var role = villager.role().definition();
        assign(registered, villager, new RoleDefinition(role.id(), role.text(), Team.GOOD, RoleArchetype.VILLAGER,
            role.abilityIds(), RosterModifiers.NONE, List.of(), List.of(),
             List.of(RoleModifierBinding.persistsAfterDeath("test_registration", (context, identity) -> List.of(
                new net.methanium.veiled.game.information.registration.RegistrationIdentity("butler", Team.GOOD, RoleArchetype.BURDENER)))),
            List.of(), role.scores(), RoleSetupHooks.NONE, List.of(), List.of()));
        registered.advanceRound();
        registered.effects().apply(List.of(resolve(registered, 0, "fang_gu_kill", target(registered, 1))), DeathCause.NIGHT_KILL);
        assertFalse(villager.alive());
        assertTrue(registered.players().getFirst().alive());
    }

    @Test
    void independentAssassinContributionStillKillsTransformedSuccessor() {
        var session = session("fang_gu", "butler", "assassin", "chef", "monk");
        var old = session.players().getFirst();
        var victim = session.players().get(1);
        var effects = new ResolutionAccumulator();
        effects.lethal(new LethalAttempt(old.id(), victim.id(), "fang_gu_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
        effects.lethal(new LethalAttempt(session.players().get(2).id(), victim.id(), "assassin_kill", AttackKind.ABILITY_KILL, LethalPolicy.UNSTOPPABLE));
        apply(session, effects);
        assertFalse(old.alive());
        assertFalse(victim.alive());
        assertEquals("fang_gu", victim.role().definition().id());
        var death = session.ledger().latestDeath(victim.id()).orElseThrow();
        assertEquals(1, death.sources().size());
        assertEquals("assassin_kill", death.sources().getFirst().abilityId());
    }

    private static void apply(GameSession session, ResolutionAccumulator effects) {
        var owner = session.players().getFirst();
        var ability = ability(owner, "fang_gu_kill");
        session.effects().apply(List.of(new AbilityResolution(ability,
            new AbilityIntent(owner.id(), ability.instanceId(), target(session, 1)), effects, true)), DeathCause.NIGHT_KILL);
    }
}
