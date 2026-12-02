package net.methanium.veiled.game.action;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.participant.admin.AdminActor;
import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.role.attack.HydraTestSupport;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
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
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;

import net.methanium.veiled.game.mechanics.action.night.NightPreparation;

import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;

import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.mechanics.choice.DeferredChoiceService.*;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.prompt.*;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.session.error.GameRuleException;

class DeferredChoiceServiceTest {
    @Test void causalDependenciesWaitWithoutBlockingIndependentWork() {
        var session = session("klutz", "klutz", "imp", "chef", "soldier");
        SessionTestAccess.beginFreeDay(session, 0);
        var owner = session.players().getFirst();
        var capability = ability(owner, "klutz_choice");
        var first = session.choices().acquire(owner.id(), capability, new GameEvent.GameStarted(),
            TargetSpec.publicPlayer(true, false), RolePolicy.RETAIN_ACQUIRED, Checkpoint.CASCADE,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP, Set.of(), null, OutcomeRelevance.CAN_CHANGE_OUTCOME);
        var secondOwner = session.players().get(1);
        var dependent = session.choices().acquire(secondOwner.id(), ability(secondOwner, "klutz_choice"), new GameEvent.GameStarted(),
            TargetSpec.publicPlayer(true, false), RolePolicy.RETAIN_ACQUIRED, Checkpoint.CASCADE,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP, Set.of(first.id()), null, OutcomeRelevance.CAN_CHANGE_OUTCOME);
        session.choices().confirm(secondOwner.id(), dependent.id(), target(session, 3));
        session.resolution().pump();
        assertEquals(State.READY, dependent.state());
        assertTrue(session.resolution().stable());
        assertTrue(session.ledger().publicActions().isEmpty());
        session.answerPrompt(owner.id(), first.id(), target(session, 3));
        assertEquals(State.RESOLVED, first.state());
        assertEquals(State.RESOLVED, dependent.state());
        assertEquals(2, session.ledger().publicActions().size());
    }

    @Test void simultaneousChoicesCommitOneLethalBatch() {
        var session = session("moonchild", "moonchild", "imp", "chef", "soldier", "slayer");
        SessionTestAccess.beginFreeDay(session, 0);
        var group = UUID.randomUUID();
        var first = session.choices().acquire(session.players().get(0).id(), ability(session.players().get(0), "moonchild_choice"),
            new GameEvent.GameStarted(), TargetSpec.publicPlayer(true, false), RolePolicy.RETAIN_ACQUIRED, Checkpoint.CASCADE,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP, Set.of(), group, OutcomeRelevance.CAN_CHANGE_OUTCOME);
        var second = session.choices().acquire(session.players().get(1).id(), ability(session.players().get(1), "moonchild_choice"),
            new GameEvent.GameStarted(), TargetSpec.publicPlayer(true, false), RolePolicy.RETAIN_ACQUIRED, Checkpoint.CASCADE,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP, Set.of(), group, OutcomeRelevance.CAN_CHANGE_OUTCOME);
        session.choices().confirm(first.owner(), first.id(), target(session, 3));
        session.resolution().pump();
        assertTrue(session.players().get(3).alive());
        session.answerPrompt(second.owner(), second.id(), target(session, 4));
        var deaths = session.ledger().deaths();
        assertEquals(2, deaths.size());
        assertEquals(deaths.get(0).batchId(), deaths.get(1).batchId());
        assertEquals(State.RESOLVED, first.state());
        assertEquals(State.RESOLVED, second.state());
    }

    @Test void informationOnlyObligationDoesNotHoldVictory() {
        var session = session("ravenkeeper", "monk", "imp", "chef", "soldier");
        var owner = session.players().getFirst();
        session.choices().acquire(owner.id(), ability(owner, "ravenkeeper_info"), new GameEvent.GameStarted(),
            TargetSpec.publicPlayer(true, false), RolePolicy.RETAIN_ACQUIRED, Checkpoint.CASCADE,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP, Set.of(), null, OutcomeRelevance.INFORMATION_ONLY);
        session.executePlayer(session.players().get(2).id());
        assertTrue(session.resolution().stable());
        assertTrue(session.checkWinConditions());
        assertEquals(Team.GOOD, session.outcome().winningTeam());
        assertEquals(1, session.choices().pending().size());
    }

    @Test void confirmationUsesPublicLifeAndRejectsAnotherOwner() {
        var session = session("klutz", "monk", "imp", "chef", "soldier");
        var owner = session.players().getFirst();
        session.executePlayer(owner.id());
        var choice = session.choices().pending().getFirst();
        SessionTestAccess.beginLaterNight(session, 0);
        session.players().get(1).markDead();
        assertThrows(GameRuleException.class, () -> session.choices().confirm(session.players().get(1).id(), choice.id(), target(session, 2)));
        assertDoesNotThrow(() -> session.choices().confirm(owner.id(), choice.id(), target(session, 1)));
        session.resolution().pump();
        assertEquals(State.RESOLVED, choice.state());
    }

    @Test void resolutionBudgetResumesPreparationWithoutRerollingOrRestarting() {
        String previous = System.getProperty("veiled.resolution.candidatesPerTick");
        System.setProperty("veiled.resolution.candidatesPerTick", "2");
        try {
            var session = session("moonchild", "monk", "imp", "chef", "soldier", "slayer");
            SessionTestAccess.beginLaterNight(session, 0);
            var owner = session.players().getFirst();
            var calls = new AtomicInteger();
            var choice = session.choices().acquire(owner.id(), ability(owner, "moonchild_choice"), new GameEvent.GameStarted(),
                TargetSpec.publicPlayer(true, false), RolePolicy.RETAIN_ACQUIRED, Checkpoint.NIGHT_PREPARATION,
                context -> { calls.incrementAndGet(); return java.util.Optional.of(new PromptAnswer.Target(target(session, 1))); },
                Set.of(), null, OutcomeRelevance.CAN_CHANGE_OUTCOME);
            session.resolution().pump();
            session.forceCloseNightSelection();
            var preparation = session.nightPreparation();
            assertEquals(net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.DEFERRED, session.resolution().status());
            assertFalse(preparation.resolverStarted());
            for (int tick = 1; tick < 200 && !preparation.resolverStarted(); tick++) session.tick(tick);
            assertTrue(preparation.resolverStarted());
            assertEquals(NightPreparation.PreparationStep.DONE, preparation.step());
            assertEquals(State.RESOLVED, choice.state());
            assertEquals(1, calls.get());
            assertEquals(1, session.ledger().deaths().size());
            preparation.advance();
            assertEquals(1, calls.get());
        } finally {
            if (previous == null) System.clearProperty("veiled.resolution.candidatesPerTick");
            else System.setProperty("veiled.resolution.candidatesPerTick", previous);
        }
    }

    @Test void carriedDeathRejectsCollectiveContributionBeforeItsSelectionHook() {
        var session = HydraTestSupport.hydraSession("moonchild", "hydra", "poisoner", "goon", "chef", "soldier", "slayer", "monk");
        var source = session.players().getFirst();
        var accomplice = session.players().get(2);
        PlayerTestAccess.setTeamOverride(accomplice, Team.GOOD);
        session.executePlayer(source.id());
        var choice = session.choices().pending().getFirst();
        session.choices().confirm(source.id(), choice.id(), target(session, 2));
        SessionTestAccess.beginLaterNight(session, 0);
        HydraTestSupport.choose(session, 1, 3, 4);
        HydraTestSupport.choose(session, 2, 3, 4);
        var preparation = NightAdmissionTestAccess.preparation(session);
        preparation.advance();
        assertFalse(accomplice.alive());
        var locked = session.collectiveNightActions().lockedHydra().orElseThrow();
        assertFalse(locked.participants().contains(accomplice.id()));
        assertFalse(locked.selections().containsKey(accomplice.id()));
        assertTrue(session.ledger().abilityDecisions().stream().noneMatch(value -> value.actor().equals(accomplice.id())));
    }

    @Test void confirmedChoiceSettlesWithoutWaitingForIndependentInput() {
        var session = session("klutz", "klutz", "monk", "imp", "chef", "soldier");
        session.executePlayer(session.players().get(0).id());
        session.executePlayer(session.players().get(1).id());
        var choice = session.choices().pending().getFirst();
        session.choices().confirm(choice.owner(), choice.id(), target(session, 2));
        assertEquals(State.READY, choice.state());
        session.resolution().pump();
        assertEquals(State.RESOLVED, choice.state());
        assertEquals(1, session.choices().pending().size());
        assertTrue(session.resolution().stable());
        assertFalse(session.prompts().hasPending());
        assertThrows(GameRuleException.class, () -> session.choices().confirm(choice.owner(), choice.id(), target(session, 2)));
        assertEquals(1, session.ledger().publicActions().size());
    }

    @Test void acquiredChoiceSurvivesMeetingReturnHomeNightAndReplacementRole() {
        var session = session("klutz", "monk", "imp", "chef", "soldier", "slayer");
        var owner = session.players().getFirst();
        SessionTestAccess.beginMeeting(session, 0);
        session.executePlayer(owner.id());
        var choice = session.choices().pending().getFirst();
        session.onMeetingFinished();
        assertEquals(MatchPhase.RETURN_HOME, session.phase());
        session.resolveEvent(session.roles().transform(owner.id(), session.content().role("chef")));
        session.life().revive(owner.id()).ifPresent(session::resolveEvent);
        session.skipPhase(new AdminActor(null, "test"));
        assertEquals(MatchPhase.NIGHT_SELECTION, session.phase());
        assertSame(choice, session.choices().pending().getFirst());
        session.answerPrompt(owner.id(), choice.id(), target(session, 1));
        session.resolution().pump();
        assertEquals(State.RESOLVED, choice.state());
        assertEquals(1, session.ledger().publicActions().size());
    }

    @Test void carriedDeathExcludesUseSelectionHookAndOrdinaryAction() {
        var session = session("moonchild", "monk", "goon", "imp", "chef", "soldier");
        var owner = session.players().getFirst();
        var monk = session.players().get(1);
        session.executePlayer(owner.id());
        var choice = session.choices().pending().getFirst();
        session.choices().confirm(owner.id(), choice.id(), target(session, 1));
        SessionTestAccess.beginLaterNight(session, 0);
        var guard = ability(monk, "monk_protect");
        int uses = guard.usesRemaining();
        session.actions().select(monk.id(), guard.instanceId(), target(session, 2));
        var preparation = NightAdmissionTestAccess.preparation(session);
        preparation.advance();
        assertFalse(monk.alive());
        assertEquals(uses, guard.usesRemaining());
        assertTrue(preparation.admitted().isEmpty());
        assertEquals(Team.NEUTRAL, session.players().get(2).effectiveTeam());
        assertFalse(session.statuses().find(monk, CoreStatuses.POISONED, session.players().get(2).id()).isPresent());
        assertTrue(session.ledger().abilityDecisions().stream().noneMatch(value -> value.actor().equals(monk.id())));
        assertEquals(MatchPhase.NIGHT_SELECTION, session.ledger().latestDeath(monk.id()).orElseThrow().phase());
        assertNotEquals(MatchPhase.NIGHT_RESOLUTION, session.ledger().latestDeath(monk.id()).orElseThrow().logicalPhase());
    }

    @Test void oldLifeAndOldRoleSelectionsCannotReturnButFreshSelectionsCan() {
        var session = session("monk", "imp", "chef", "soldier", "slayer");
        SessionTestAccess.beginLaterNight(session, 0);
        var owner = session.players().getFirst();
        var guard = ability(owner, "monk_protect");
        session.actions().select(owner.id(), guard.instanceId(), target(session, 2));
        owner.markDead();
        owner.revive();
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(owner, guard));
        session.actions().select(owner.id(), guard.instanceId(), target(session, 2));
        var frozen = NightAdmissionTestAccess.freeze(session);
        assertEquals(1, NightAdmissionTestAccess.admit(session, frozen).size());
        assign(session, owner, session.content().role("monk"));
        assertTrue(NightAdmissionTestAccess.admit(session, frozen).isEmpty());
    }

    @Test void deathAfterAdmissionRetainsNormalPendingDeathPolicy() {
        var session = session("imp", "monk", "chef", "soldier", "slayer");
        SessionTestAccess.beginLaterNight(session, 0);
        var owner = session.players().getFirst();
        var attack = ability(owner, "imp_kill");
        session.actions().select(owner.id(), attack.instanceId(), target(session, 2));
        var action = NightAdmissionTestAccess.admit(session, NightAdmissionTestAccess.freeze(session)).getFirst();
        NightAdmissionTestAccess.commit(session, action);
        owner.markDead();
        assertEquals(PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, attack.definition().pendingDeathPolicy());
        var result = new AbilityExecutor(session).executeLocked(action);
        assertTrue(result.successful());
        assertEquals(1, result.effects().lethalAttempts().size());
        assertThrows(IllegalStateException.class, () -> new AbilityExecutor(session).executePending(action.intent()));
    }

    @Test void fallbackAndEffectsAreStoredAcrossResumedTicksAndFinalDeathChains() {
        var session = session("moonchild", "moonchild", "monk", "imp", "chef", "soldier", "slayer");
        var first = session.players().getFirst();
        var second = session.players().get(1);
        session.choices().saveContingency(first.id(), ability(first, "moonchild_choice").instanceId(), target(session, 1));
        session.choices().saveContingency(second.id(), ability(second, "moonchild_choice").instanceId(), target(session, 2));
        session.executePlayer(first.id());
        SessionTestAccess.beginLaterNight(session, 0);
        var preparation = NightAdmissionTestAccess.preparation(session);
        preparation.advance();
        for (int tick = 1; tick <= 5; tick++) {
            session.choices().tick(tick);
            session.resolution().pumpForTick(tick);
            preparation.advance();
        }
        assertEquals(NightPreparation.PreparationStep.DONE, preparation.step());
        assertTrue(preparation.resolverStarted());
        assertEquals(3, session.ledger().deaths().size());
        assertEquals(2, session.choices().obligations().size());
        assertTrue(session.choices().obligations().stream().allMatch(value -> value.state() == State.RESOLVED && value.fallbackSelected()));
        assertFalse(session.prompts().hasPending());
    }

    @Test void klutzClaimPreventsEveryOrdinaryNightEffectAndPendingStateStaysPrivate() {
        var session = session("klutz", "monk", "imp", "chef", "soldier", "slayer");
        var owner = session.players().getFirst();
        session.executePlayer(owner.id());
        var choice = session.choices().pending().getFirst();
        var views = new net.methanium.veiled.network.projection.gameplay.PlayerViewService();
        assertEquals(1, views.build(session, owner.id()).prompts().size());
        assertTrue(views.build(session, session.players().get(1).id()).prompts().isEmpty());
        SessionTestAccess.beginLaterNight(session, 0);
        var monk = session.players().get(1);
        session.actions().select(monk.id(), ability(monk, "monk_protect").instanceId(), target(session, 4));
        session.choices().confirm(owner.id(), choice.id(), target(session, 2));
        var preparation = NightAdmissionTestAccess.preparation(session);
        session.resolution().pump();
        preparation.advance();
        assertEquals("klutz_chose_evil", session.outcome().ruleId());
        assertFalse(preparation.resolverStarted());
        assertTrue(preparation.admitted().isEmpty());
        assertEquals(1, ability(monk, "monk_protect").usesRemaining());
        assertTrue(session.players().get(2).alive());
    }

    @Test void failedSettlementRetainsAnswerAndDiagnosticWithoutRetry() {
        var session = session("klutz", "monk", "imp", "chef", "soldier");
        var owner = session.players().getFirst();
        var calls = new AtomicInteger();
        var definition = new AbilityDefinition("broken_choice", "", "", AbilityTrigger.ON_DEATH, ActionWindow.NONE,
            ResolutionTiming.IMMEDIATE, ResolutionStep.DEATH_EFFECTS, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_RESOLUTION_ATTEMPT, UseResetPolicy.NEVER, OwnerLifePolicy.ON_DEATH_ONLY,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, 1, TargetRules.OTHER_LIVING_PLAYER,
            (context, intent, out) -> { calls.incrementAndGet(); throw new IllegalStateException("diagnostic"); });
        var source = session.newAbilityInstance(owner, definition);
        var choice = session.choices().acquire(owner.id(), source, new GameEvent.GameStarted(),
            TargetSpec.publicPlayer(true, false), RolePolicy.RETAIN_ACQUIRED, Checkpoint.CASCADE,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP, Set.of(), null, OutcomeRelevance.CAN_CHANGE_OUTCOME);
        session.choices().confirm(owner.id(), choice.id(), target(session, 1));
        session.resolution().pump();
        session.resolution().pumpForTick(1);
        assertEquals(State.RESOLVING, choice.state());
        assertNotNull(choice.answer());
        assertNotNull(choice.failure());
        assertEquals(1, calls.get());
        assertEquals(net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED, session.resolution().status());
    }
}
