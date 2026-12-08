package net.methanium.veiled.game.role.content;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;
import net.methanium.veiled.game.mechanics.effect.CommittedEffectSource;
import net.methanium.veiled.game.mechanics.effect.ExecutionWinEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments;
import net.methanium.veiled.game.content.core.roles.state.GrantedInstigatorAbilities;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.game.content.core.roles.policies.TwinRules;



import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.policy.*;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.choice.DeferredChoiceService;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.content.core.*;
import net.methanium.veiled.game.knowledge.information.registration.*;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import net.methanium.veiled.game.mechanics.schedule.*;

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
            PlayerTestAccess.addAbility(player, instance);
            return instance;
        });
        return ExpandedRoleTestSupport.resolve(session, player, ability, target);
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
        SessionTestAccess.beginLaterNight(session, 0);
        // Settle through the normal night-resolution phase, rather than a client death message.
        session.forceCloseNightSelection();
        attack(session, 0, 1, LethalPolicy.NORMAL);
        assertTrue(session.players().getFirst().alive());
        assertTrue(session.ledger().deaths().isEmpty());
        var pending = (ScheduledDeath) session.schedule().pending().getFirst();
        assertEquals(PhaseOccurrence.lethal(2), pending.due());
        SessionTestAccess.advanceRound(session);
        session.schedule().settleDeaths(pending.due());
        assertFalse(session.players().getFirst().alive());
        assertEquals(1, session.ledger().deaths().size());

        var second = session("forgetful", "monk", "headsman");
        attack(second, 0, 2, LethalPolicy.NORMAL);
        assertFalse(second.players().getFirst().alive());
        assertTrue(second.schedule().pending().isEmpty());
    }

    @Test void deferredExecutionKeepsTheBallotAndUsesOnlyCountedVotes() {
        var base = session("forgetful", "chef", "butler", "tribunal", "monk", "vendetta");
        var hands = new net.methanium.veiled.game.mechanics.meeting.HandStateService();
        var players = new java.util.LinkedHashMap<UUID, net.methanium.veiled.game.participant.player.GamePlayer>();
        base.players().forEach(player -> players.put(player.id(), player));
        var session = new GameSession(base.matchId(), new net.methanium.veiled.game.fixtures.FakeMatchHost(),
            base.config(), base.rosterConfiguration(), base.map(), players, base.roster(), 0, hands,
            new net.methanium.veiled.debug.InMemoryMatchAuditStore(), base.content());
        SessionTestAccess.beginMeeting(session, 0);
        session.beginMeetingDiscussion();
        var victim = session.players().getFirst();
        var counted = session.players().get(1);
        var butler = session.players().get(2);
        var master = session.players().get(4);
        var memory = butler.role().memory();
        memory.set(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.BUTLER_MASTER_DAY, session.round());
        memory.set(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.BUTLER_MASTER, master.id());
        session.nominate(counted.id(), victim.id());
        hands.set(counted.id(), net.methanium.veiled.game.mechanics.meeting.HandState.UP);
        hands.set(butler.id(), net.methanium.veiled.game.mechanics.meeting.HandState.UP);
        TestSessionFactory.finishNominationVote(session);

        var nomination = session.ledger().nominationsInRound(session.round()).getFirst();
        var initial = session.executePlayerRecord(victim.id(), nomination.nominationId());
        assertFalse(initial.died());
        assertEquals(nomination.round(), initial.origin().ballot().round());
        var commitment = (ScheduledDeath) session.schedule().pending().getFirst();
        assertEquals(initial.origin(), commitment.request().executionOrigin());
        assertEquals(List.of(counted.id()),
            net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.yesVoters(session, initial));
        assertTrue(session.ledger().votesInRound(nomination.round()).stream().anyMatch(vote ->
            vote.voter().equals(butler.id()) && vote.lockedIntent() == net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent.YES
                && !vote.effectiveYes()));

        session.roles().transform(victim.id(), session.content().role("poisoner"));
        SessionTestAccess.advanceRound(session);
        session.schedule().settleDeaths(PhaseOccurrence.execution(session.round()));
        var settled = session.ledger().executions().getLast();
        assertTrue(settled.died());
        assertEquals(nomination.round() + 1, settled.round());
        assertEquals(initial.origin(), settled.origin());
        assertEquals(List.of(counted.id()),
            net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.yesVoters(session, settled));

        var tribunal = session.players().get(3);
        var excluded = net.methanium.veiled.game.content.core.abilities.action.TribunalAttackAbilities
            .tribunalSpec(session, tribunal.id(), session.round()).excludedPlayers();
        assertFalse(excluded.contains(counted.id()));
        assertTrue(excluded.contains(butler.id()));
        var retaliation = session.selectedRoles()
            .facts(net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.Retaliation.class).getFirst();
        assertEquals("poisoner", settled.executedRole().roleId());
        assertEquals(List.of(counted.id()), retaliation.voters());
    }

    @Test void committedExecutionIgnoresLaterProtectionAndAnotherDeathCancelsIt() {
        for (boolean diesBeforeMaturity : List.of(false, true)) {
            var session = session("forgetful", "chef", "headsman", "soldier", "monk");
            SessionTestAccess.beginMeeting(session, 0);
            session.beginMeetingDiscussion();
            var victim = session.players().getFirst();
            var attempt = session.executePlayerRecord(victim.id());
            assertFalse(attempt.died());
            assertNull(attempt.origin().ballot());

            if (diesBeforeMaturity) session.deaths().resolve(victim.id(), DeathCause.ABILITY);
            else session.roles().transform(victim.id(), session.content().role("fool"));

            SessionTestAccess.advanceRound(session);
            session.schedule().settleDeaths(PhaseOccurrence.execution(session.round()));
            assertFalse(victim.alive());
            assertTrue(session.schedule().pending().isEmpty());
            assertEquals(1, session.ledger().deaths().size());
            var executions = session.ledger().executions().stream().filter(execution -> execution.died()).toList();
            assertEquals(diesBeforeMaturity ? 0 : 1, executions.size());
            if (!diesBeforeMaturity) {
                assertEquals(attempt.origin(), executions.getFirst().origin());
                assertTrue(net.methanium.veiled.game.content.core.roles.state.SelectedRoleState
                    .yesVoters(session, executions.getFirst()).isEmpty());
            }
        }
    }

    @Test void forgerOverridesACompleteIdentityOnlyForInformationAndExpires() {
        var session = session("forger", "recluse", "headsman", "monk");
        SessionTestAccess.beginLaterNight(session, 0);
        var target = session.players().get(1).id();
        var result = resolve(session, 0, "forger_choose", new AbilityTarget.PlayerRoleGuessTarget(target, "butler"));
        assertTrue(result.successful());
        new EffectResolver(session).apply(List.of(result), DeathCause.ABILITY);
        var identity = session.registration().beginQuery(session.players().get(3).id(), RegistrationPurpose.INFORMATION).resolve(target);
        assertEquals(new RegistrationIdentity("butler", Team.GOOD, RoleArchetype.BURDENER), identity);
        assertFalse(session.registration().beginQuery(null, RegistrationPurpose.WIN_EVALUATION).possibilities(target).contains(identity));
        assertEquals("recluse", session.player(target).role().definition().id());
        SessionTestAccess.advanceRound(session);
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
        SessionTestAccess.beginLaterNight(session, 0);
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
        var resolver = NightAdmissionTestAccess.advancePreparation(session, new EffectResolver(session));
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
        SessionTestAccess.beginLaterNight(session, 0);
        var goon = session.players().getFirst();
        var monk = session.players().get(1);
        var choice = monk.abilities().getFirst();
        session.actions().select(monk.id(), choice.instanceId(), new AbilityTarget.PlayerTarget(goon.id()));
        session.actions().forceResolveNightDecisions();
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        assertEquals(Team.GOOD, goon.effectiveTeam());
        assertTrue(session.statuses().find(monk, CoreStatuses.POISONED).isPresent());
        assertTrue(monk.alive());
    }

    @Test void twinBlockerAppliesToGoodClaimsUntilEitherTwinIsDeadOrChangesRole() {
        var session = session("good_twin", "evil_twin", "headsman");
        var good = session.players().getFirst();
        var evil = session.players().get(1);
        var headsman = session.players().getLast();
        var evaluator = new net.methanium.veiled.game.mechanics.win.rules.WinConditionEvaluator(session);
        session.ledger().causalFact(session.factContext(), new TwinRules.TwinPair(good.id(), evil.id()));
        assertEquals(Team.BAD, evaluator.evaluateDetailed(Set.of()).decision().orElseThrow().outcome().winningTeam());

        TestSessionFactory.applyStatus(session, new StatusApplication(headsman.id(), evil.id(), CoreStatuses.DEVOURED, 1));
        session.committedEffects().addWinEffect(new ExecutionWinEffect(
            new CommittedEffectSource(good.id(), good.roleGeneration(), UUID.randomUUID(),
                "good_twin", "test", Team.GOOD, RoleArchetype.VILLAGER),
            headsman.id(), 10L, session.round(), Team.GOOD, WinPriority.ROLE_OVERRIDE, "committed_good", "test"));
        session.ledger().execution(net.methanium.veiled.game.history.life.ExecutionRecord.successful(
            session.round(), 0, headsman.id(), null, 1L, 10L));
        headsman.markDead();
        var evaluation = evaluator.evaluateDetailed(Set.of("twin_veto"));
        assertTrue(evaluation.decision().isEmpty());
        assertTrue(evaluation.blockedClaims().stream().anyMatch(claim -> claim.claim().ruleId().equals("committed_good")));
        var blocked = evaluation.blockedClaims().getFirst();
        assertEquals(Team.GOOD, blocked.claim().winningTeam());
        var blocker = blocked.blockers().getFirst();
        assertEquals("twin_veto", blocker.id());
        assertEquals(evil.id(), blocker.owner());
        assertEquals(net.methanium.veiled.game.history.role.HistoricalIdentity.from(evil), blocker.ownerIdentity());

        good.markDead();
        assertTrue(evaluator.evaluateDetailed(Set.of()).blockers().isEmpty());
        good.revive();
        evil.markDead();
        assertTrue(evaluator.evaluateDetailed(Set.of()).blockers().isEmpty());
        evil.revive();
        session.roles().transform(evil.id(), session.content().role("poisoner"));
        assertEquals(Team.GOOD, evaluator.evaluateDetailed(Set.of()).decision().orElseThrow().outcome().winningTeam());
    }

    @Test void twinBlockerAppliesToAResolvedDeferredGoodClaim() {
        var session = TestSessionFactory.createLegacyConfiguredRoles("good_twin", "evil_twin", "headsman", "chef");
        session.players().forEach(player -> ExpandedRoleTestSupport.assign(session, player, player.role().definition()));
        var good = session.players().getFirst();
        var evil = session.players().get(1);
        session.ledger().causalFact(session.factContext(), new TwinRules.TwinPair(good.id(), evil.id()));
        var definition = new AbilityDefinition("deferred_good", "", "", AbilityTrigger.ON_DEATH, ActionWindow.NONE,
            ResolutionTiming.IMMEDIATE, ResolutionStep.DEATH_EFFECTS, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_RESOLUTION_ATTEMPT, UseResetPolicy.NEVER, OwnerLifePolicy.ALIVE_OR_DEAD,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, 1, TargetRules.OTHER_LIVING_PLAYER,
            (context, intent, out) -> {
                out.causalFact(new WinClaim(Team.GOOD, WinPriority.ROLE_OVERRIDE, "deferred_good", "test", good.id(), "good_twin"));
                return true;
            });
        var choice = session.choices().acquire(good.id(), session.newAbilityInstance(good, definition),
            new GameEvent.GameStarted(), TargetSpec.publicPlayer(true, false),
            DeferredChoiceService.RolePolicy.RETAIN_ACQUIRED, DeferredChoiceService.Checkpoint.CASCADE,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP, Set.of(), null,
            DeferredChoiceService.OutcomeRelevance.CAN_CHANGE_OUTCOME);
        session.choices().confirm(good.id(), choice.id(), new AbilityTarget.PlayerTarget(evil.id()));
        session.resolution().pump();
        var evaluation = session.winConditions().evaluateDetailed(Set.of());
        var blocked = evaluation.blockedClaims().stream().filter(claim -> claim.claim().ruleId().equals("deferred_good"))
            .findFirst().orElseThrow();
        assertEquals(evil.id(), blocked.blockers().getFirst().owner());
    }

    @Test void potentialManEmitsAnInstigatorNightKillAndRecordsItsSource() {
        var session = TestSessionFactory.createConfiguredRoles(5L, TestSessionFactory.fastConfig().build(), Set.of(),
            "potential_man_accomplice", "chef", "general", "empath");
        SessionTestAccess.beginLaterNight(session, 0);
        var actor = session.players().getFirst();
        var victim = session.players().get(1);
        var ability = session.newAbilityInstance(actor, session.content().ability("potential_man_attempt"));
        PlayerTestAccess.addAbility(actor, ability);
        var result = new AbilityExecutor(session).execute(new AbilityIntent(actor.id(), ability.instanceId(),
            new AbilityTarget.PlayerTarget(victim.id())), null);
        assertTrue(result.successful());
        assertEquals(AttackKind.DEMON_NIGHT_KILL, result.effects().lethalAttempts().getFirst().attackKind());
        session.applyAbilityResolutions(List.of(result));
        var death = session.ledger().deaths().getFirst();
        assertEquals(victim.id(), death.victim());
        assertTrue(death.causedByInstigatorKill());
        assertEquals(actor.id(), death.sources().getFirst().actor());
        assertEquals("potential_man_attempt", death.sources().getFirst().abilityId());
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
            SessionTestAccess.beginLaterNight(session, 0);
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
        SessionTestAccess.beginLaterNight(session, 0);
        var endpoints = new AbilityTarget.PlayerListTarget(List.of(session.players().get(1).id(), session.players().get(4).id()));
        session.actions().select(session.players().getFirst().id(), ExpandedRoleTestSupport.ability(session.players().getFirst(), "cartographer_info").instanceId(), endpoints);
        session.actions().forceResolveNightDecisions();
        var first = resolve(session, 0, "cartographer_info", endpoints);
        assertEquals(2, first.effects().observations().getFirst().mechanicalValue().integerValue());
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        session.players().get(1).markDead();
        session.players().get(2).markDead();
        session.players().getFirst().markDead();
        var second = resolve(session, 0, "cartographer_info", endpoints);
        assertTrue(second.successful());
        assertEquals(1, second.effects().observations().getFirst().mechanicalValue().integerValue());
    }

    @Test void mimicCopiesTheVictimSnapshotAndNotASubsequentTransformation() {
        var session = session("mimic", "empath", "monk", "soldier", "poisoner", "butler");
        SessionTestAccess.beginLaterNight(session, 0);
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
        var session = session("harbinger", "scarlet_woman", "monk", "soldier", "empath", "washerwoman");
        GrantedInstigatorAbilities.refreshPermissions(session);
        var mark = resolve(session, 0, "harbinger_mark", new AbilityTarget.PlayerTarget(session.players().get(3).id()));
        new EffectResolver(session).apply(List.of(mark), DeathCause.ABILITY);
        session.executePlayer(session.players().getFirst().id());
        SessionTestAccess.beginLaterNight(session, 0);
        var successor = session.players().get(1);
        var kill = successor.abilities().stream().filter(ability -> ability.definition().id().equals("harbinger_kill")).findFirst().orElseThrow();
        session.actions().select(successor.id(), kill.instanceId(), new AbilityTarget.PlayerTarget(session.players().get(3).id()));
        session.actions().forceResolveNightDecisions();
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        var result = resolve(session, 1, "harbinger_kill", new AbilityTarget.PlayerTarget(session.players().get(3).id()));
        assertTrue(result.successful());
        assertEquals(LethalPolicy.UNSTOPPABLE, result.effects().lethalAttempts().getFirst().policy());
        SessionTestAccess.advanceRound(session);
        assertTrue(HarbingerCommitments.attackMark(session).isEmpty());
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
            var plan = new net.methanium.veiled.game.content.role.roster.calibration.RosterSampler(content, new RosterPlanner(content))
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
