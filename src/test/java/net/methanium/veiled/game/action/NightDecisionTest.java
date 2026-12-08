package net.methanium.veiled.game.action;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.runtime.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.session.state.MatchPhase;

class NightDecisionTest {
    private GameSession session;
    private net.methanium.veiled.game.participant.player.GamePlayer actor;
    private net.methanium.veiled.game.participant.player.GamePlayer target;

    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        session = TestSessionFactory.createNightSelection(2);
        actor = session.players().getFirst();
        target = session.players().get(1);
    }

    @Test
    void requiredActionBlocksNightUntilSelected() {
        var ability = addAbility("advocate_choose");
        assertFalse(session.actions().nightComplete(actor));
        assertFalse(session.actions().allNightDecisionsResolved());
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));

        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));

        assertEquals(NightDecisionState.SELECTED, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().nightComplete(actor));
        assertTrue(session.actions().nightComplete(target));
        assertTrue(session.actions().allNightDecisionsResolved());
        session.tick(6);
        assertEquals(MatchPhase.GAME_END, session.phase());
    }

    @Test
    void requiredChoiceWithoutALegalTargetLeavesTheNightReady() {
        var ability = addAbility("advocate_choose");
        target.markDead();
        var views = new net.methanium.veiled.network.projection.gameplay.PlayerViewService();
        assertFalse(views.build(session, actor.id()).abilities().getFirst().availableNow());
        assertTrue(session.actions().nightReady(actor.id()));
        var rejection = assertThrows(GameRuleException.class,
            () -> session.selectAbility(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id())));
        assertEquals("INVALID_TARGET", rejection.code());
        assertTrue(session.actions().nightReady(actor.id()));
    }

    @Test
    void onlyApparentNightKillCanBeSelectedByAGoodActor() {
        var match = TestSessionFactory.createConfiguredRoles("soldier", "lunatic", "imp", "chef");
        var soldier = match.players().getFirst();
        var lunatic = match.players().get(1);
        var mechanical = match.newAbilityInstance(soldier, match.content().ability("imp_kill"));
        PlayerTestAccess.addAbility(soldier, mechanical);
        match.selectedRoles().presentLunatic(lunatic, "imp");
        SessionTestAccess.beginLunaticNight(match);

        var views = new net.methanium.veiled.network.projection.gameplay.PlayerViewService();
        var choice = new AbilityTarget.PlayerTarget(match.players().getLast().id());
        assertFalse(views.build(match, soldier.id()).abilities().getFirst().availableNow());
        var rejection = assertThrows(GameRuleException.class,
            () -> match.selectAbility(soldier.id(), mechanical.instanceId(), choice));
        assertEquals("ABILITY_UNAVAILABLE", rejection.code());

        var apparent = lunatic.abilities().getFirst();
        assertTrue(views.build(match, lunatic.id()).abilities().getFirst().availableNow());
        match.selectAbility(lunatic.id(), apparent.instanceId(), choice);
        assertEquals(NightDecisionState.SELECTED, match.actions().nightDecisionState(lunatic, apparent));
        var admitted = NightAdmissionTestAccess.admit(match, NightAdmissionTestAccess.freeze(match)).getFirst();
        assertEquals(apparent.instanceId(), admitted.ability().instanceId());
        var resolution = new net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor(match).executeLocked(admitted);
        assertTrue(resolution.successful());
        assertTrue(resolution.effects().lethalAttempts().isEmpty());
    }

    @Test
    void poisonedInformationChoiceStaysAvailableAndResolvesAsUnreliable() {
        var match = TestSessionFactory.createConfiguredRoles("dreamer", "imp", "monk", "saint");
        SessionTestAccess.beginLaterNight(match, 0);
        var dreamer = match.players().getFirst();
        var subject = match.players().get(1);
        var ability = match.newAbilityInstance(dreamer, match.content().ability("dreamer_info"));
        PlayerTestAccess.addAbility(dreamer, ability);
        TestSessionFactory.applyStatus(match, new net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication(
            subject.id(), dreamer.id(), net.methanium.veiled.game.content.core.CoreStatuses.POISONED, 1));

        assertTrue(new net.methanium.veiled.network.projection.gameplay.PlayerViewService()
            .build(match, dreamer.id()).abilities().getFirst().availableNow());
        match.selectAbility(dreamer.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(subject.id()));
        var admitted = NightAdmissionTestAccess.admit(match, NightAdmissionTestAccess.freeze(match)).getFirst();
        var resolution = new net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor(match).executeLocked(admitted);
        assertTrue(resolution.successful());
        assertFalse(resolution.effects().observations().isEmpty());
        assertTrue(resolution.effects().unreliableInformationForced());
    }

    @Test
    void selectedDecisionRemainsSelectedAfterNightCloses() {
        var ability = addAbility("advocate_choose");
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));

        session.forceCloseNightSelection();

        assertEquals(NightDecisionState.SELECTED, session.actions().nightDecisionState(actor, ability));
        assertEquals(new AbilityTarget.PlayerTarget(target.id()),
            session.actions().selectedTarget(actor.id(), ability.instanceId()));
    }

    @Test
    void optionalAbilityRequiresSelectionOrPass() {
        var ability = addAbility("assassin_kill");
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
        assertFalse(session.actions().nightComplete(actor));
        session.actions().passNightAbility(actor.id(), ability.instanceId());
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().nightComplete(actor));
    }

    @Test
    void optionalActionNeedsSelectionOrPassAndClearRestoresUnresolved() {
        var ability = addAbility("assassin_kill");
        assertFalse(session.actions().nightComplete(actor));

        session.actions().passNightAbility(actor.id(), ability.instanceId());
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().nightComplete(actor));

        session.actions().clearNightDecision(actor.id(), ability.instanceId());
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
        assertFalse(session.actions().nightComplete(actor));
    }

    @Test
    void requiredActionCannotBePassed() {
        var ability = addAbility("advocate_choose");
        assertThrows(GameRuleException.class, () ->
            session.actions().passNightAbility(actor.id(), ability.instanceId()));
    }

    @Test
    void forceResolvesUnresolvedNightDecision() {
        var ability = addAbility("advocate_choose");
        assertFalse(session.actions().allNightDecisionsResolved());

        int forced = session.actions().forceResolveNightDecisions();

        assertEquals(1, forced);
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().allNightDecisionsResolved());
    }

    @Test
    void targetedForceLeavesOtherPlayersDecisionsUnresolved() {
        var disconnectedChoice = addAbility("advocate_choose");
        var connectedChoice = session.newAbilityInstance(target, AbilityRegistry.get("advocate_choose"));
        PlayerTestAccess.addAbility(target, connectedChoice);

        int forced = session.actions().forceResolveNightDecisions(actor.id());

        assertEquals(1, forced);
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, disconnectedChoice));
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(target, connectedChoice));
    }

    @Test
    void emptyPoTargetIsASelectedChargeDecision() {
        PlayerTestAccess.setRole(actor, new net.methanium.veiled.game.content.role.definition.RoleInstance(net.methanium.veiled.game.content.role.definition.RoleRegistry.get("po")));
        SessionTestAccess.beginLaterNight(session, 0L);
        var ability = addAbility("po_kill");
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerListTarget(List.of()));

        assertEquals(NightDecisionState.SELECTED, session.actions().nightDecisionState(actor, ability));
    }

    @Test
    void unavailableFirstNightAbilityDoesNotBlockCompletion() {
        var ability = addAbility("monk_protect");

        assertEquals(NightDecisionState.NOT_APPLICABLE, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().nightComplete(actor));
    }

    @Test
    void playersWithoutAbilitiesAreAutomaticallyReady() {
        assertTrue(session.actions().nightComplete(actor));
        assertTrue(session.actions().nightComplete(target));
        assertTrue(session.actions().allNightDecisionsResolved());
        assertTrue(session.actions().nightReady(actor.id()));
        assertTrue(session.actions().nightReady(target.id()));
        assertTrue(session.actions().allNightDecisionsResolved());
    }

    @Test
    void optionalPassMakesPlayerReadyAndClearMakesPlayerUnready() {
        var ability = addAbility("assassin_kill");
        assertFalse(session.actions().nightReady(actor.id()));
        session.actions().passNightAbility(actor.id(), ability.instanceId());
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, ability));
        assertTrue(session.actions().nightReady(actor.id()));
        session.actions().clearNightDecision(actor.id(), ability.instanceId());
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
        assertFalse(session.actions().nightReady(actor.id()));
    }

    @Test
    void requiredChoiceMustBeSelectedBeforeReady() {
        var ability = addAbility("advocate_choose");
        assertFalse(session.actions().nightReady(actor.id()));
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        assertTrue(session.actions().nightReady(actor.id()));
    }

    @Test
    void immediateNightActionCountsAsSelected() {
        AbilityInstance ability = addImmediateNightAbility();
        AbilityTarget.PlayerTarget selection = new AbilityTarget.PlayerTarget(target.id());
        session.actions().select(actor.id(), ability.instanceId(), selection);
        assertEquals(NightDecisionState.SELECTED, session.actions().nightDecisionState(actor, ability));
        assertEquals(selection, session.actions().selectedTarget(actor.id(), ability.instanceId()));
        assertTrue(session.actions().nightComplete(actor));
    }

    @Test
    void immediateNightActionCanBeClearedBeforeAdmission() {
        AbilityInstance ability = addImmediateNightAbility();
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        assertDoesNotThrow(() -> session.actions().clearNightDecision(actor.id(), ability.instanceId()));
    }

    @Test
    void immediateNightSelectionCanBeEditedWithoutSpendingUses() {
        AbilityInstance ability = addImmediateNightAbility();
        AbilityTarget.PlayerTarget selection = new AbilityTarget.PlayerTarget(target.id());
        session.actions().select(actor.id(), ability.instanceId(), selection);
        assertEquals(2, ability.usesRemaining());
        assertDoesNotThrow(() -> session.actions().select(actor.id(), ability.instanceId(), selection));
        assertEquals(2, ability.usesRemaining());
    }

    @Test
    void immediateNightDecisionResetsOnNextNight() {
        AbilityInstance ability = addImmediateNightAbility();
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        assertEquals(NightDecisionState.SELECTED, session.actions().nightDecisionState(actor, ability));
        session.actions().beginNight();
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
    }

    @Test
    void disconnectedPlayerStillBlocksNight() {
        var ability = addAbility("advocate_choose");
        actor.setConnected(false);
        session.tick(1);
        assertEquals(MatchPhase.NIGHT_SELECTION, session.phase());
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
    }

    @Test
    void administratorCanForceDisconnectedDecision() {
        var ability = addAbility("advocate_choose");
        actor.setConnected(false);
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
        session.forceCloseNightSelection();
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, ability));
        assertEquals(MatchPhase.GAME_END, session.phase());
    }

    @Test
    void paidSelectionCanBeEditedClearedAndPassedWithBoundedRefund() {
        var ability = addPaidAbility(ConsumptionTiming.ON_SELECTION);
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        assertEquals(1, ability.usesRemaining());
        assertTrue(new net.methanium.veiled.network.projection.gameplay.PlayerViewService().build(session, actor.id())
            .abilities().stream().filter(view -> view.id().equals(ability.definition().id())).findFirst().orElseThrow().availableNow());
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        assertEquals(1, ability.usesRemaining());
        session.actions().clearNightDecision(actor.id(), ability.instanceId());
        assertEquals(NightDecisionState.UNRESOLVED, session.actions().nightDecisionState(actor, ability));
        assertEquals(1, ability.usesRemaining());
        session.actions().clearNightDecision(actor.id(), ability.instanceId());
        assertEquals(1, ability.usesRemaining());
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        session.actions().passNightAbility(actor.id(), ability.instanceId());
        assertEquals(NightDecisionState.PASSED, session.actions().nightDecisionState(actor, ability));
        assertEquals(1, ability.usesRemaining());
        assertFalse(NightAdmissionTestAccess.lockAllAndSnapshot(session).containsKey(ability.instanceId()));
    }

    @Test
    void lockConsumesOnlyOnceAndRejectedClearDoesNotRefund() {
        var ability = addPaidAbility(ConsumptionTiming.ON_LOCK);
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        session.actions().clearNightDecision(actor.id(), ability.instanceId());
        assertEquals(1, ability.usesRemaining());
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        var snapshot = NightAdmissionTestAccess.lockAllAndSnapshot(session);
        assertEquals(0, ability.usesRemaining());
        assertEquals(snapshot, NightAdmissionTestAccess.lockAllAndSnapshot(session));
        assertEquals(0, ability.usesRemaining());
        assertThrows(GameRuleException.class, () -> session.actions().clearNightDecision(actor.id(), ability.instanceId()));
        assertEquals(0, ability.usesRemaining());
    }

    @Test
    void frozenNightRejectsBeforeCheckingTheTarget() {
        var ability = addPaidAbility(ConsumptionTiming.ON_LOCK);
        session.selectAbility(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        NightAdmissionTestAccess.lockAllAndSnapshot(session);

        assertFalse(new net.methanium.veiled.network.projection.gameplay.PlayerViewService()
            .build(session, actor.id()).abilities().getFirst().availableNow());
        var rejection = assertThrows(GameRuleException.class,
            () -> session.selectAbility(actor.id(), ability.instanceId(), new AbilityTarget.NoTarget()));
        assertEquals("NIGHT_CHOICES_LOCKED", rejection.code());
    }

    @Test
    void roleAndLifeChangesAfterFreezeInvalidateAdmission() {
        for (boolean changeRole : java.util.List.of(false, true)) {
            var match = TestSessionFactory.createNightSelection(2);
            var owner = match.players().getFirst();
            var ability = match.newAbilityInstance(owner, match.content().ability("advocate_choose"));
            PlayerTestAccess.addAbility(owner, ability);
            match.selectAbility(owner.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(match.players().getLast().id()));
            var frozen = NightAdmissionTestAccess.freeze(match);
            assertEquals(1, frozen.size());
            if (changeRole) {
                match.roles().transform(owner.id(), match.content().role("monk"));
            } else {
                owner.markDead();
                owner.revive();
            }
            assertTrue(NightAdmissionTestAccess.admit(match, frozen).isEmpty());
        }
    }

    @Test
    void admittedActionCanResolveAfterItsOwnerDies() {
        session = TestSessionFactory.createLegacyConfiguredRoles("soldier", "soldier");
        actor = session.players().getFirst();
        target = session.players().getLast();
        SessionTestAccess.beginInitialNight(session, 0);
        var ability = addImmediateNightAbility();
        session.selectAbility(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        var admitted = NightAdmissionTestAccess.admit(session, NightAdmissionTestAccess.freeze(session)).getFirst();
        actor.markDead();
        assertTrue(new net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor(session)
            .executeLocked(admitted).successful());
    }

    @Test
    void transformationRefundsSelectionReservationBeforeRemovingAbility() {
        var ability = addPaidAbility(ConsumptionTiming.ON_SELECTION);
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        session.roles().transform(actor.id(), session.content().role("soldier"));
        assertEquals(1, ability.usesRemaining());
        assertFalse(NightAdmissionTestAccess.lockAllAndSnapshot(session).containsKey(ability.instanceId()));
    }

    private AbilityInstance addPaidAbility(ConsumptionTiming consumptionTiming) {
        var base = AbilityRegistry.get("assassin_kill");
        var paid = new AbilityDefinition(base.id(), base.nameTranslationKey(), "", base.trigger(), base.actionWindow(),
            ResolutionTiming.NIGHT_END, base.resolutionStep(), base.deliveryTiming(), consumptionTiming,
            base.resetPolicy(), base.ownerLifePolicy(), base.pendingDeathPolicy(), base.targetValidationPolicy(),
            1, base.targetRule(), base.effect(), base.availabilityRule(), base.targetSpec(),
            base.triggerInteraction(), base.promptVisibility(), base.actionVisibility());
        var ability = new AbilityInstance(paid);
        PlayerTestAccess.addAbility(actor, ability);
        return ability;
    }

    @Test
    void clearedSelectionDoesNotEnterSnapshot() {
        var ability = addAbility("assassin_kill");
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        session.actions().clearNightDecision(actor.id(), ability.instanceId());
        session.actions().forceResolveNightDecisions();
        assertFalse(NightAdmissionTestAccess.lockAllAndSnapshot(session).containsKey(ability.instanceId()));
    }

    @Test
    void replacementIsTheOnlyLockedTarget() {
        session = TestSessionFactory.createNightSelection(3);
        actor = session.players().getFirst();
        target = session.players().get(1);
        var ability = addAbility("advocate_choose");
        session.actions().select(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target.id()));
        var replacement = new AbilityTarget.PlayerTarget(session.players().get(2).id());
        session.actions().select(actor.id(), ability.instanceId(), replacement);
        assertEquals(replacement, NightAdmissionTestAccess.lockAllAndSnapshot(session).get(ability.instanceId()).target());
    }

    private net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance addAbility(String id) {
        var ability = session.newAbilityInstance(actor, AbilityRegistry.get(id));
        PlayerTestAccess.addAbility(actor, ability);
        return ability;
    }

    private AbilityInstance addImmediateNightAbility() {
        net.methanium.veiled.game.content.role.definition.RoleRegistry.initialize();
        PlayerTestAccess.setRole(actor, new net.methanium.veiled.game.content.role.definition.RoleInstance(
            net.methanium.veiled.game.content.role.definition.RoleRegistry.get("mayor")));
        AbilityInstance instance = new AbilityInstance(immediateNightDefinition());
        PlayerTestAccess.addAbility(actor, instance);
        return instance;
    }

    private static AbilityDefinition immediateNightDefinition() {
        return new AbilityDefinition("assassin_kill", "ability.test_immediate_night", "",
            AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, ResolutionTiming.IMMEDIATE, ResolutionStep.INFORMATION,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER, OwnerLifePolicy.ALIVE_ONLY,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_AND_RESOLUTION, 2,
            TargetRules.OTHER_LIVING_PLAYER, (context, intent, effects) -> true, AbilityAvailability.ALWAYS,
            TargetSpec.player(true, false), null, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            ActionVisibility.PRIVATE, null, ChoiceRequirement.REQUIRED, PromptTimeoutPolicies.WAIT, DysfunctionPolicy.NO_EFFECT);
    }
}
