package net.methanium.veiled.game.action;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import static net.methanium.veiled.game.fixtures.RoleAbilityTestSupport.postLethalEvent;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.mechanics.schedule.ScheduledDeath;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.DeathSource;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.mechanics.resolution.*;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.status.StatusFlag;

class RuleResolutionBudgetTest {

    @Test
    void meetingWaitsWhenLeavingASegmentStartsAnotherCascade() {
        var session = TestSessionFactory.createConfiguredRoles("beloved", "monk", "saint", "imp", "chef");
        var beloved = session.players().getFirst();
        PlayerTestAccess.addAbility(beloved, new AbilityInstance(AbilityRegistry.get("beloved_poison")));
        scheduleDeathForLeavingPositioning(session, beloved.id());

        long deadline = session.currentTick() + session.config().meetingTicks();
        var budget = session.resolution().workBudgetForTick(deadline);
        while (budget.trySpend()) { }
        session.tick(deadline);

        assertTrue(beloved.alive(), "Scheduled death preparation waits for the next work allowance");
        assertFalse(session.resolution().stable());
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());

        for (long tick = deadline + 1; tick <= deadline + 20 && session.meeting().state() == MeetingState.DISCUSSION; tick++) {
            session.tick(tick);
        }
        assertFalse(beloved.alive());
        assertTrue(session.resolution().stable());
        assertNotEquals(MeetingState.DISCUSSION, session.meeting().state());
    }

    @Test
    void aDeathSettledWhenLeavingASegmentCanEndTheMatch() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        scheduleDeathForLeavingPositioning(session, session.players().getFirst().id());

        session.tick(session.currentTick() + session.config().meetingTicks());

        assertEquals(MatchPhase.GAME_END, session.phase());
        assertNotNull(session.outcome());
    }

    private static void scheduleDeathForLeavingPositioning(GameSession session, java.util.UUID victim) {
        SessionTestAccess.beginMeeting(session, 0);
        session.schedule().advanceOccurrence();
        var positioning = session.schedule().occurrence();
        session.schedule().add(new ScheduledDeath(java.util.UUID.randomUUID(), positioning, positioning,
            new DeathRequest(victim, DeathCause.ABILITY, List.of(), false)));
        session.beginMeetingDiscussion();
        var entering = session.schedule().occurrence();
        assertEquals(entering, session.schedule().occurrence());
        assertTrue(session.player(victim).alive());
    }

    @Test
    void marionettistFinishesTheSelectedRoundScanBeforeEmittingItsAttack() {
        var session = TestSessionFactory.createConfiguredRoles("marionettist", "chambermaid", "monk", "soldier");
        var seats = session.playersBySeat();
        var owner = seats.getFirst();
        var chosen = seats.get(1);
        var decision = java.util.UUID.randomUUID();
        for (int index = 0; index < 20; index++) {
            session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(chosen.id(), decision, "chambermaid_info",
                AbilityDecisionRecord.DecisionKind.SELECTED, new AbilityTarget.PlayerTarget(seats.getLast().id())));
        }
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(chosen.id(), decision, "chambermaid_info",
            AbilityDecisionRecord.DecisionKind.SELECTED, new AbilityTarget.PlayerListTarget(List.of(chosen.id(), seats.get(2).id()))));
        SessionTestAccess.advanceRound(session);
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(chosen.id(), decision, "chambermaid_info",
            AbilityDecisionRecord.DecisionKind.SELECTED, new AbilityTarget.PlayerTarget(owner.id())));

        var ability = session.newAbilityInstance(owner, AbilityRegistry.get("marionettist_kill"));
        var target = new AbilityTarget.PlayerTarget(chosen.id());
        var context = new ResolutionContext(session, ability, null, owner.id(), false, session.round() - 1);
        var intent = new AbilityIntent(owner.id(), ability.instanceId(), target);
        var output = new ResolutionAccumulator();
        var work = ability.definition().effect().begin(context, intent, output);

        advanceInSingleOperationSlices(work, 150, () -> assertTrue(output.lethalAttempts().isEmpty()));
        assertTrue(work.completedValue());
        assertEquals(seats.get(2).id(), output.lethalAttempts().getFirst().target());

        var cancelledOutput = new ResolutionAccumulator();
        var cancelled = ability.definition().effect().begin(context, intent, cancelledOutput);
        assertFalse(cancelled.advance(new ResolutionWorkBudget(3)));
        cancelled.cancel();
        assertThrows(IllegalStateException.class, () -> cancelled.advance(new ResolutionWorkBudget(150)));
        assertTrue(cancelledOutput.lethalAttempts().isEmpty());
    }

    @Test
    void lethalPreparationYieldsBeforeCommittingOneDeathBatch() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        var source = session.players().getFirst();
        var first = session.players().get(1);
        var second = session.players().get(2);
        var primary = new DeathSource(source.id(), "first", AttackKind.ABILITY_KILL, Team.BAD, RoleArchetype.INSTIGATOR);
        var secondary = new DeathSource(source.id(), "second", AttackKind.ABILITY_KILL, Team.BAD, RoleArchetype.INSTIGATOR);
        var requests = List.of(
            new DeathRequest(first.id(), DeathCause.ABILITY, List.of(primary), false),
            new DeathRequest(second.id(), DeathCause.ABILITY, List.of(primary), false),
            new DeathRequest(first.id(), DeathCause.ABILITY, List.of(secondary), false));
        var deaths = new ArrayList<DeathRecord>();
        var work = session.deaths().beginFinalLethal(requests, new ArrayList<>(), (request, fact) -> {
            assertFalse(first.alive());
            assertFalse(second.alive());
        }, deaths::addAll);

        advanceInSingleOperationSlices(work, 200, () -> assertEquals(first.alive(), second.alive()));

        assertEquals(List.of(first.id(), second.id()), deaths.stream().map(death -> death.victim()).toList());
        assertEquals(List.of(primary, secondary), deaths.getFirst().sources());
        assertEquals(deaths.getFirst().batchId(), deaths.getLast().batchId());
        assertEquals(3, deaths.getFirst().livingBeforeBatch());
        assertEquals(1, deaths.getFirst().livingAfterBatch());
    }

    private static void advanceInSingleOperationSlices(ExactWork<?> work, int maxSlices, Runnable whilePending) {
        assertFalse(work.advance(new ResolutionWorkBudget(0)));
        for (int slice = 0; slice < maxSlices; slice++) {
            if (work.advance(new ResolutionWorkBudget(1))) return;
            whilePending.run();
        }
        fail("Rule work did not complete within " + maxSlices + " slices");
    }

    @Test
    void belovedPoisonKeepsItsTargetAndNextRandomDrawAcrossSeatScanYields() {
        assertEquals(runBelovedPoison(100_000), runBelovedPoison(1));
    }

    private List<Integer> runBelovedPoison(long operationsPerTick) {
        var session = TestSessionFactory.createConfiguredRoles("beloved", "monk", "saint", "imp");
        var owner = session.players().getFirst();
        PlayerTestAccess.addAbility(owner, new AbilityInstance(AbilityRegistry.get("beloved_poison")));
        var death = session.deaths().resolve(owner.id(), DeathCause.ABILITY);
        var coordinator = new RuleResolutionCoordinator(session,
            new ResolutionLimits(100, 1_000, 100, operationsPerTick, 1_000_000));
        coordinator.enqueueBatch(List.of(new GameEvent.PlayerDied(death)));
        for (int tick = 0; tick < 1_000 && !coordinator.stable(); tick++) coordinator.pumpForTick(tick);

        assertTrue(coordinator.stable(), coordinator.failure());
        var poisoned = session.playersBySeat().stream()
            .filter(player -> session.statuses().find(player, CoreStatuses.POISONED, owner.id()).isPresent())
            .toList();
        assertEquals(1, poisoned.size());
        assertTrue(poisoned.getFirst().alive());
        return List.of(poisoned.getFirst().seatIndex(), session.random().choose(List.of(1, 2, 3, 4, 5)));
    }

    @Test
    void laterPoisonImmunityStillPrecedesEarlierPoisonAcrossMechanicalSlices() {
        var session = TestSessionFactory.createLegacyConfiguredRoles("imp", "monk", "saint");
        var actor = session.players().getFirst();
        var target = session.players().getLast();
        PlayerTestAccess.addAbility(actor, new AbilityInstance(postLethalEvent("a_poison", AbilityTrigger.ON_MORNING,
            (context, intent, output) -> {
                output.status(new StatusApplication(actor.id(), target.id(), CoreStatuses.POISONED, 1));
                return true;
            })));
        PlayerTestAccess.addAbility(actor, new AbilityInstance(postLethalEvent("b_immunity", AbilityTrigger.ON_MORNING,
            (context, intent, output) -> {
                output.status(new StatusApplication(actor.id(), target.id(), CoreStatuses.POISON_PROTECTION, 1));
                return true;
            })));
        var coordinator = new RuleResolutionCoordinator(session, new ResolutionLimits(100, 1_000, 100, 1, 1_000));
        coordinator.enqueueBatch(List.of(new GameEvent.MorningStarted(0)));

        for (int tick = 0; tick < 1_000 && !coordinator.stable(); tick++) {
            coordinator.pumpForTick(tick);
            assertFalse(session.statuses().hasFlag(target, StatusFlag.POISONED));
        }
        assertTrue(coordinator.stable(), coordinator.failure());
        assertTrue(session.statuses().hasFlag(target, StatusFlag.POISON_IMMUNE));
    }

    @Test
    void slowLegacyCallbackOverrunsOnceAndTheNextCandidateWaitsForAnotherTick() {
        var session = TestSessionFactory.createLegacyConfiguredRoles("imp", "monk", "saint");
        var owner = session.players().getFirst();
        var clock = new AtomicLong();
        var calls = new ArrayList<String>();
        var observations = new ArrayList<ResolutionObserver.Observation>();
        PlayerTestAccess.addAbility(owner, new AbilityInstance(postLethalEvent("a_slow", AbilityTrigger.ON_MORNING,
            (context, intent, output) -> {
                calls.add("slow");
                clock.addAndGet(8);
                return true;
            })));
        PlayerTestAccess.addAbility(owner, new AbilityInstance(postLethalEvent("b_following", AbilityTrigger.ON_MORNING,
            (context, intent, output) -> {
                calls.add("following");
                return true;
            })));
        var observer = new ResolutionObserver() {
            @Override
            public void observed(Observation observation) {
                observations.add(observation);
            }
        };
        var coordinator = new RuleResolutionCoordinator(session, new ResolutionLimits(100, 1_000, 100),
            observer, 5, clock::get);

        coordinator.enqueueBatch(List.of(new GameEvent.MorningStarted(0)));
        coordinator.pumpForTick(0);
        coordinator.pumpForTick(0);
        assertEquals(List.of("slow"), calls);
        var overruns = observations.stream().filter(ResolutionObserver.Observation::timeOverrun).toList();
        assertEquals(1, overruns.size());
        assertEquals(8, overruns.getFirst().executionNanos());

        coordinator.pumpForTick(1);
        assertEquals(List.of("slow", "following"), calls);
        assertTrue(coordinator.stable(), coordinator.failure());
    }

    @Test
    void oneCandidateResumesWithoutRepeatingItsEffectsOrRng() {
        assertEquals(runExactWork(100), runExactWork(1));
    }

    private List<Integer> runExactWork(long operationsPerTick) {
        var session = TestSessionFactory.createLegacyConfiguredRoles("imp", "monk", "saint");
        var actor = session.players().getFirst();
        var starts = new AtomicInteger();
        var operations = new AtomicInteger();
        var delivered = new ArrayList<Integer>();
        AbilityEffect.Resumable effect = (context, intent, output) -> {
            starts.incrementAndGet();
            return new ExactWork<>() {
                public boolean advance(ResolutionWorkBudget budget) {
                    while (operations.get() < 5) {
                        if (!budget.trySpend()) return false;
                        operations.incrementAndGet();
                    }
                    return true;
                }

                public Boolean completedValue() {
                    delivered.add(session.random().choose(List.of(1, 2, 3, 4, 5)));
                    return true;
                }
            };
        };
        var ability = new AbilityInstance(postLethalEvent("exact", AbilityTrigger.ON_MORNING, effect));
        PlayerTestAccess.addAbility(actor, ability);
        var limits = new ResolutionLimits(10_000, 100_000, 1_000, operationsPerTick, 100);
        var coordinator = new RuleResolutionCoordinator(session, limits);
        coordinator.enqueueBatch(List.of(new GameEvent.MorningStarted(0)));
        coordinator.pumpForTick(0);
        if (operationsPerTick == 1) {
            assertEquals(PublicResolutionProgress.PROCESSING, coordinator.publicProgress());
            assertTrue(delivered.isEmpty());
            coordinator.pumpForTick(0);
            assertEquals(1, operations.get());
        }

        for (int tick = 1; tick <= limits.maxOperationsPerCascade() && !coordinator.stable(); tick++) {
            coordinator.pumpForTick(tick);
        }
        assertTrue(coordinator.stable(), coordinator.failure());
        assertEquals(PublicResolutionProgress.READY, coordinator.publicProgress());
        assertEquals(1, starts.get());
        assertEquals(5, operations.get());
        assertEquals(0, ability.usesRemaining());
        assertEquals(1, delivered.size());
        delivered.add(session.random().choose(List.of(1, 2, 3, 4, 5)));
        return List.copyOf(delivered);
    }

    @Test
    void finiteCascadeHasIdenticalOrderingAcrossBudgets() {
        assertEquals(runFinite(100_000), runFinite(1));
    }

    private List<String> runFinite(long budget) {
        var session = TestSessionFactory.createLegacyConfiguredRoles("imp", "monk", "saint");
        var calls = new ArrayList<String>();
        for (var player : session.playersBySeat()) {
            for (String id : List.of("b", "a")) {
                var definition = postLethalEvent(id, AbilityTrigger.ON_ABILITY_RESOLVED, (context, intent, output) -> {
                    calls.add(context.player(intent.actorId()).seatIndex() + ":" + id);
                    return true;
                });
                PlayerTestAccess.addAbility(player, new AbilityInstance(definition));
            }
        }
        var coordinator = new RuleResolutionCoordinator(session, new ResolutionLimits(budget, 100_000, 1_000));
        var owner = session.players().getFirst();
        coordinator.enqueueBatch(List.of(new GameEvent.AbilityResolved(owner.id(), java.util.UUID.randomUUID(), "seed", List.of())));
        int ticks = 0;
        do { coordinator.pumpForTick(ticks++); } while (!coordinator.stable() && ticks < 10_000);
        assertTrue(coordinator.stable(), coordinator.failure());
        assertEquals(6, calls.size());
        assertEquals(List.of("0:a", "0:b", "1:a", "1:b", "2:a", "2:b"), calls);
        assertEquals(0, session.prompts().pending().size());
        coordinator.pumpForTick(ticks);
        assertEquals(6, calls.size());
        return calls;
    }

    @Test
    void cycleFailsAtTotalLimitAndCannotResume() {
        var session = TestSessionFactory.createLegacyConfiguredRoles("imp", "monk", "saint");
        var owner = session.players().getFirst();
        var calls = new AtomicInteger();
        var base = postLethalEvent("cycle", AbilityTrigger.ON_ABILITY_RESOLVED, (context, intent, output) -> {
            calls.incrementAndGet();
            return true;
        });
        var ability = new AbilityInstance(new AbilityDefinition(base.id(), base.nameTranslationKey(), base.descriptionTranslationKey(),
            base.trigger(), base.actionWindow(), base.resolutionTiming(), base.resolutionStep(), base.deliveryTiming(),
            ConsumptionTiming.ON_SUCCESS, base.resetPolicy(), base.ownerLifePolicy(), base.pendingDeathPolicy(),
            -1, base.targetRule(), base.effect()));
        PlayerTestAccess.addAbility(owner, ability);
        var coordinator = new RuleResolutionCoordinator(session, new ResolutionLimits(2, 8, 100));
        coordinator.enqueueBatch(List.of(new GameEvent.AbilityResolved(owner.id(), ability.instanceId(), "seed", List.of())));
        for (int tick = 0; tick < 20; tick++) coordinator.pumpForTick(tick);
        assertEquals(ResolutionStatus.FAILED, coordinator.status());
        assertFalse(coordinator.stable());
        assertEquals(8, calls.get());
        assertTrue(coordinator.failure().contains("cycle"));
        assertEquals(1, session.auditEntries().stream().filter(entry -> entry.type().equals("resolution_failed")).count());
    }

    @Test
    void deferredSessionDoesNotAdvanceAnExpiredPhaseAndDoesNotReplenishItsTickBudget() {
        net.methanium.veiled.game.fixtures.SystemProperties.with("veiled.resolution.candidatesPerTick", "1", () -> {
            var session = TestSessionFactory.createLegacyConfiguredRoles("imp", "monk", "saint");
            SessionTestAccess.beginFreeDay(session, 0);
            var calls = new AtomicInteger();
            for (var player : session.players()) {
                PlayerTestAccess.addAbility(player, new AbilityInstance(postLethalEvent("morning", AbilityTrigger.ON_MORNING,
                    (context, intent, output) -> { calls.incrementAndGet(); return true; })));
            }
            session.resolveEvent(new GameEvent.MorningStarted(0));
            assertEquals(ResolutionStatus.DEFERRED, session.resolution().status());
            assertEquals(1, calls.get());
            session.resolution().pump();
            assertEquals(1, calls.get());
            session.tick(1);
            assertEquals(2, calls.get());
            assertEquals(MatchPhase.FREE_DAY, session.phase());
            assertTrue(session.phaseDeadlineExpired());
            for (long tick = 2; tick < 100 && !session.resolution().stable(); tick++) session.tick(tick);
            assertEquals(3, calls.get());
            assertTrue(session.resolution().stable());
            assertNotEquals(MatchPhase.FREE_DAY, session.phase());
        });
    }
}
