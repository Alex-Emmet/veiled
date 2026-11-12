package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.*;
import net.methanium.veiled.game.core.*;
import net.methanium.veiled.game.death.*;
import net.methanium.veiled.game.information.*;
import net.methanium.veiled.game.information.registration.*;
import net.methanium.veiled.game.role.*;
import net.methanium.veiled.game.schedule.*;

class ProposedRoleEngineTest {
    private GameSession session(String... roles) {
        var session = TestSessionFactory.createConfiguredRoles(roles);
        for (var player : session.players()) ExpandedRoleTestSupport.assign(session, player, player.role().definition());
        return session;
    }

    private AbilityResolution resolve(GameSession session, int actor, String id, AbilityTarget target) {
        var player = session.players().get(actor);
        var ability = player.abilities().stream().filter(value -> value.definition().id().equals(id)).findFirst().orElseGet(() -> {
            var instance = session.newAbilityInstance(player, session.content().ability(id));
            player.abilities().add(instance);
            return instance;
        });
        var intent = new AbilityIntent(player.id(), ability.instanceId(), target);
        return session.actions().admitted(intent) ? new AbilityExecutor(session).executePending(intent)
            : new AbilityExecutor(session).execute(intent, null);
    }

    private void attack(GameSession session, int victim, int count, LethalPolicy policy) {
        var actor = session.players().getLast();
        var ability = session.newAbilityInstance(actor, session.content().ability("headsman_kill"));
        var effects = new ResolutionAccumulator();
        for (int index = 0; index < count; index++) effects.lethal(new LethalAttempt(actor.id(), session.players().get(victim).id(),
            "headsman_kill", AttackKind.DEMON_NIGHT_KILL, policy));
        new EffectResolver(session).apply(List.of(new AbilityResolution(ability,
            new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.NoTarget()), effects, true)), DeathCause.NIGHT_KILL);
    }

    @Test void foolConsumesOnlyOneFatalAttemptAndNeverAnUnstoppableAttempt() {
        for (int count : List.of(1, 2)) {
            var session = session("fool", "monk", "headsman");
            attack(session, 0, count, LethalPolicy.NORMAL);
            assertEquals(count == 1, session.players().getFirst().alive());
            assertEquals(count == 2, session.ledger().latestDeath(session.players().getFirst().id()).isPresent());
            if (count == 1) {
                attack(session, 0, 1, LethalPolicy.UNSTOPPABLE);
                assertFalse(session.players().getFirst().alive());
            }
        }
    }

    @Test void forgetfulDoesNotDieUntilMaturityAndSecondAttemptRetiresCommitment() {
        var session = session("forgetful", "monk", "chef", "soldier", "headsman");
        session.beginLaterNightForTesting(0);
        // Settle through the normal night-resolution phase, rather than a client death message.
        session.forceCloseNightSelection();
        attack(session, 0, 1, LethalPolicy.NORMAL);
        assertTrue(session.players().getFirst().alive());
        assertTrue(session.ledger().deaths().isEmpty());
        var pending = (ScheduledDeath) session.schedule().pending().getFirst();
        assertEquals(PhaseOccurrence.lethal(2), pending.due());
        session.advanceRound();
        session.schedule().settleDeaths(pending.due());
        assertFalse(session.players().getFirst().alive());
        assertEquals(1, session.ledger().deaths().size());

        var second = session("forgetful", "monk", "headsman");
        attack(second, 0, 2, LethalPolicy.NORMAL);
        assertFalse(second.players().getFirst().alive());
        assertTrue(second.schedule().pending().isEmpty());
    }

    @Test void forgerOverridesACompleteIdentityOnlyForInformationAndExpires() {
        var session = session("forger", "recluse", "headsman", "monk");
        session.beginLaterNightForTesting(0);
        var target = session.players().get(1).id();
        var result = resolve(session, 0, "forger_choose", new AbilityTarget.PlayerRoleGuessTarget(target, "butler"));
        assertTrue(result.successful());
        new EffectResolver(session).apply(List.of(result), DeathCause.ABILITY);
        var identity = session.registration().beginQuery(session.players().get(3).id(), RegistrationPurpose.INFORMATION).resolve(target);
        assertEquals(new RegistrationIdentity("butler", Team.GOOD, RoleArchetype.BURDENER), identity);
        assertFalse(session.registration().beginQuery(null, RegistrationPurpose.WIN_EVALUATION).possibilities(target).contains(identity));
        assertEquals("recluse", session.player(target).role().definition().id());
        session.advanceRound();
        assertFalse(session.registration().beginQuery(null).possibilities(target).contains(identity));
    }

    @Test void censorDelaysStoredPoisonedInformationWithoutResampling() {
        var session = session("censor", "empath", "headsman");
        var target = session.players().get(1);
        var result = resolve(session, 0, "censor_choose", new AbilityTarget.PlayerTarget(target.id()));
        new EffectResolver(session).apply(List.of(result), DeathCause.ABILITY);
        var request = ObservationRequest.modifiable(target.id(), InformationSubject.none(), ObservationType.BOOLEAN_RESULT,
            InformationValue.yesNo(true), InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.booleans(true, true)).forcedUnreliable();
        session.information().resolve(request, DeliveryTiming.NEXT_MORNING, "test_info");
        var stored = (ScheduledObservation) session.schedule().pending().getFirst();
        assertEquals(PhaseOccurrence.morning(2), stored.due());
        session.schedule().deliverMorning(1);
        assertTrue(target.knowledge().entries().isEmpty());
        session.schedule().deliverMorning(2);
        assertEquals(stored.observation().deliveredValue(), target.knowledge().entries().getFirst().value());
        assertEquals(0, target.knowledge().entries().getFirst().round());
    }

    @Test void iceWitchSelectsInParallelAndCommitsOnlyAtNightClose() {
        var session = session("ice_witch", "monk", "headsman", "apothecary");
        session.beginLaterNightForTesting(0);
        var killer = session.players().get(2);
        var kill = killer.abilities().stream().filter(ability -> ability.definition().id().equals("headsman_kill")).findFirst().orElseThrow();
        var victim = session.players().get(3);
        session.actions().select(killer.id(), kill.instanceId(), new AbilityTarget.PlayerTarget(victim.id()));
        var witch = session.players().getFirst();
        var defer = witch.abilities().getFirst();
        session.actions().passNightAbility(witch.id(), defer.instanceId());
        session.actions().clearNightDecision(witch.id(), defer.instanceId());
        session.actions().select(witch.id(), defer.instanceId(), new AbilityTarget.NoTarget());
        assertTrue(defer.hasUses());
        assertFalse(session.nightDeferrals().active());
        assertTrue(session.publicDeclarations().isEmpty());
        session.actions().forceResolveNightDecisions();
        var resolver = new NightResolver(session, new AbilityExecutor(session), new EffectResolver(session));
        var preparation = new net.methanium.veiled.game.action.NightPreparation(session, resolver);
        preparation.advance();
        preparation.advance();
        assertTrue(resolver.complete());
        assertFalse(defer.hasUses());
        assertTrue(victim.alive());
        assertFalse(session.nightDeferrals().pending().isEmpty());
        assertTrue(session.nightDeferrals().pending().stream().noneMatch(action -> action.ability().definition().id().equals("ice_witch_defer")));
        assertFalse(session.publicDeclarations().isEmpty());
        session.roles().transform(killer.id(), session.content().role("imp"));
        assertFalse(session.nightDeferrals().pending().stream().filter(action -> action.actor().equals(killer.id()))
            .anyMatch(session.nightDeferrals()::valid));
    }

    @Test void goonTriggersOnLockedSelectionBeforeAnActionCanFail() {
        var session = session("goon", "monk", "headsman");
        session.beginLaterNightForTesting(0);
        var goon = session.players().getFirst();
        var monk = session.players().get(1);
        var choice = monk.abilities().getFirst();
        session.actions().select(monk.id(), choice.instanceId(), new AbilityTarget.PlayerTarget(goon.id()));
        session.actions().forceResolveNightDecisions();
        session.actions().lockAllAndSnapshot();
        assertEquals(Team.GOOD, goon.effectiveTeam());
        assertTrue(session.statuses().find(monk, CoreStatuses.POISONED).isPresent());
        assertTrue(monk.alive());
    }

    @Test void twinsVetoEveryGoodClaimButNotBadClaimsAndRequireTheirCurrentRoles() {
        var session = session("good_twin", "evil_twin", "headsman");
        session.ledger().causalFact(session.factContext(), new CoreProposedRoleRules.TwinPair(session.players().get(0).id(), session.players().get(1).id()));
        var good = new net.methanium.veiled.game.win.WinClaim(Team.GOOD, net.methanium.veiled.game.win.WinPriority.ROLE_OVERRIDE,
            "custom", "custom", null, null);
        var bad = new net.methanium.veiled.game.win.WinClaim(Team.BAD, net.methanium.veiled.game.win.WinPriority.ROLE_OVERRIDE,
            "custom", "custom", null, null);
        assertTrue(CoreProposedRoleRules.twinsVeto(good, session));
        assertFalse(CoreProposedRoleRules.twinsVeto(bad, session));
        session.roles().transform(session.players().get(1).id(), session.content().role("poisoner"));
        assertFalse(CoreProposedRoleRules.twinsVeto(good, session));
    }

    @Test void familyAndPairConstraintsApplyToAllRosterQueries() {
        CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var planner = new RosterPlanner(content);
        var configuration = new RosterConfiguration(new RosterCounts(2, 1, 1, 0),
            Set.of("potential_man_villager", "soldier", "monk", "butler", "good_twin", "evil_twin"));
        assertTrue(configuration.possibleRoleIds().containsAll(RoleFamilies.POTENTIAL_MAN));
        assertTrue(planner.findWithForcedRoles(configuration, 4, List.of(content.role("potential_man_villager"), content.role("potential_man_burdener"))).isEmpty());
        assertTrue(planner.findIncludingExcluding(configuration, 4, "good_twin", "evil_twin").isEmpty());
        planner.findIncluding(configuration, 4, "good_twin").ifPresent(plan -> assertTrue(plan.selectedRoles().stream().anyMatch(role -> role.id().equals("evil_twin"))));
    }

    @Test void sentinelRequiresARealDeathAndUsesTheResponsibleActor() {
        for (String victimRole : List.of("empath", "fool", "soldier")) {
            var session = session("sentinel", victimRole, "monk", "headsman");
            session.beginLaterNightForTesting(0);
            session.forceCloseNightSelection();
            var victim = session.players().get(1);
            attack(session, 1, 1, LethalPolicy.NORMAL);
            var result = resolve(session, 0, "sentinel_info", new AbilityTarget.PlayerTarget(victim.id()));
            assertTrue(result.successful());
            assertEquals(victimRole.equals("empath") ? 1 : 0, result.effects().observations().size());
            if (!victim.alive()) {
                var names = result.effects().observations().getFirst().mechanicalValue().players();
                assertEquals(2, Set.copyOf(names).size());
                assertTrue(names.contains(session.players().getLast().id()));
            }
        }
    }

    @Test void cartographerRetainsDeadEndpointsAndExcludesNightDeathsFromItsCount() {
        var session = session("cartographer", "monk", "poisoner", "headsman", "empath");
        session.beginLaterNightForTesting(0);
        var endpoints = new AbilityTarget.PlayerListTarget(List.of(session.players().get(1).id(), session.players().get(4).id()));
        session.actions().select(session.players().getFirst().id(), ExpandedRoleTestSupport.ability(session.players().getFirst(), "cartographer_info").instanceId(), endpoints);
        session.actions().forceResolveNightDecisions();
        session.actions().lockAllAndSnapshot();
        var first = resolve(session, 0, "cartographer_info", endpoints);
        assertEquals(2, first.effects().observations().getFirst().mechanicalValue().integerValue());
        session.players().get(1).markDead();
        session.players().get(2).markDead();
        session.players().getFirst().markDead();
        var second = resolve(session, 0, "cartographer_info", endpoints);
        assertTrue(second.successful());
        assertEquals(1, second.effects().observations().getFirst().mechanicalValue().integerValue());
    }

    @Test void mimicCopiesTheVictimSnapshotAndNotASubsequentTransformation() {
        var session = session("mimic", "empath", "monk", "soldier", "poisoner", "butler");
        session.beginLaterNightForTesting(0);
        session.forceCloseNightSelection();
        var target = session.players().get(1);
        var result = resolve(session, 0, "mimic_kill", new AbilityTarget.PlayerTarget(target.id()));
        session.applyAbilityResolutions(List.of(result), DeathCause.NIGHT_KILL);
        assertFalse(target.alive());
        session.roles().transform(target.id(), session.content().role("spy"));
        assertEquals("empath", session.registration().beginQuery(null).resolve(session.players().getFirst().id()).roleId());
        assertEquals("mimic", session.registration().beginQuery(null, RegistrationPurpose.ABILITY_RULE)
            .resolve(session.players().getFirst().id()).roleId());
    }

    @Test void harbingerMarkSurvivesSuccessionAndExpiresAfterItsAttackNight() {
        var session = session("harbinger", "scarlet_woman", "monk", "soldier", "empath");
        CoreProposedCommitments.refreshPermissions(session);
        var mark = resolve(session, 0, "harbinger_mark", new AbilityTarget.PlayerTarget(session.players().get(3).id()));
        new EffectResolver(session).apply(List.of(mark), DeathCause.ABILITY);
        session.executePlayer(session.players().getFirst().id());
        session.beginLaterNightForTesting(0);
        var successor = session.players().get(1);
        var kill = successor.abilities().stream().filter(ability -> ability.definition().id().equals("harbinger_kill")).findFirst().orElseThrow();
        session.actions().select(successor.id(), kill.instanceId(), new AbilityTarget.PlayerTarget(session.players().get(3).id()));
        session.actions().forceResolveNightDecisions();
        session.actions().lockAllAndSnapshot();
        var result = resolve(session, 1, "harbinger_kill", new AbilityTarget.PlayerTarget(session.players().get(3).id()));
        assertTrue(result.successful());
        assertEquals(LethalPolicy.UNSTOPPABLE, result.effects().lethalAttempts().getFirst().policy());
        session.advanceRound();
        assertTrue(CoreProposedCommitments.attackMark(session).isEmpty());
    }

    @Test void goonUsesItsOwnNeutralSlot() {
        CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var configuration = new RosterConfiguration(new RosterCounts(1, 0, 0, 0, 1),
            Set.of("goon", "goon_burdener", "soldier", "saint"));
        var includeGoon = new RosterSamplingRules(roster -> roster.selectedRoles().stream()
            .anyMatch(role -> RoleFamilies.GOON.contains(role.id())), "include-goon");
        var slots = new java.util.HashSet<RoleArchetype>();
        for (int seed = 0; seed < 40; seed++) {
            var plan = new net.methanium.veiled.game.role.RosterSampler(content, new RosterPlanner(content))
                .sample(configuration, 2, List.of(), includeGoon,
                    new java.util.Random(seed * 100003L));
            var goon = plan.selectedRoles().stream().filter(role -> RoleFamilies.GOON.contains(role.id())).findFirst().orElseThrow();
            slots.add(goon.rosterArchetype());
            assertTrue(RosterPreflight.validate(configuration, new RoleRoster(java.util.Map.of(), plan.selectedRoles(), plan.actualCounts()), content).isEmpty());
        }
        assertEquals(Set.of(RoleArchetype.NEUTRAL), slots);
    }

    @Test void mummerFunctionalPassivesWorkWithoutChangingTrueRole() {
        var session = session("mummer", "monk", "headsman");
        var mummer = session.players().getFirst();
        mummer.role().setFunctionalDefinition(session.content().role("soldier"));
        mummer.role().setApparentDefinition(session.content().role("soldier"));
        attack(session, 0, 1, LethalPolicy.NORMAL);
        assertTrue(mummer.alive());
        assertEquals(RoleArchetype.BURDENER, mummer.role().definition().archetype());
        assertEquals("soldier", session.registration().beginQuery(null).resolve(mummer.id()).roleId());
        session.roles().transform(mummer.id(), session.content().role("empath"));
        attack(session, 0, 1, LethalPolicy.NORMAL);
        assertFalse(mummer.alive());
    }
}
