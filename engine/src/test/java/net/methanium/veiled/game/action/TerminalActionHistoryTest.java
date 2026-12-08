package net.methanium.veiled.game.action;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.content.core.roles.state.SelectedRoleState;
import net.methanium.veiled.game.fixtures.RoleAbilityTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.action.ActionInterruption;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.ActionResolutionStatus;
import net.methanium.veiled.game.history.action.TerminalInformationProjectionRecord;
import net.methanium.veiled.game.history.action.TerminalInformationProjectionRecord.OmittedOutput;
import net.methanium.veiled.game.history.information.ObservationGeneratedRecord;
import net.methanium.veiled.game.history.semantics.PassiveEvidenceFact;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.EvaluationMode;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.mechanics.resolution.ResolutionStatus;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.Test;

class TerminalActionHistoryTest {
    @Test
    void endingDuringApplicationPreservesTheCommittedImmunity() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint", "chef");
        var result = immunity(session);
        var recipient = session.players().getLast();
        var application = session.effects().beginApplication(List.of(result), DeathCause.ABILITY);
        for (int slice = 0; slice < 20 && !session.statuses().hasFlag(recipient, StatusFlag.POISON_IMMUNE); slice++) {
            assertFalse(application.advance(new ResolutionWorkBudget(1)));
        }
        assertTrue(session.statuses().hasFlag(recipient, StatusFlag.POISON_IMMUNE));

        session.beginGameEnd();

        var history = onlyResolution(session);
        assertEquals(result.executionId(), history.executionId());
        assertEquals(result.ability().instanceId(), history.abilityInstanceId());
        assertEquals(ActionResolutionStatus.INTERRUPTED, history.status());
        assertEquals(new ActionInterruption(ActionInterruption.Cause.MATCH_ENDED, ActionInterruption.Stage.APPLICATION,
            null, true), history.interruption());
        assertTrue(session.historySealed());
    }

    @Test
    void aLateApplicationFailureKeepsTheIncidentAndAnEarlierMutation() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint", "chef");
        var applied = immunity(session);
        var broken = result(session);
        broken.effects().transform(new RoleTransformEffect(broken.intent().actorId(), UUID.randomUUID(), "chef"));

        session.applyAbilityResolutions(List.of(applied, broken));
        assertEquals(ResolutionStatus.FAILED, session.resolution().status());
        session.advanceTerminalPreparation(1);

        var records = session.ledger().factValues(ActionResolutionRecord.class);
        assertEquals(List.of(applied.executionId(), broken.executionId()), records.stream().map(ActionResolutionRecord::executionId).toList());
        var first = records.getFirst().interruption();
        var last = records.getLast().interruption();
        assertEquals(ActionInterruption.Cause.RESOLUTION_FAILED, first.cause());
        assertEquals(first.incidentId(), last.incidentId());
        assertTrue(first.effectsApplied());
        assertFalse(last.effectsApplied());
        assertNotNull(first.incidentId());
    }

    @Test
    void recapWaitsForTheNextFinalizationSlice() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint", "chef");
        var actions = new ArrayList<AbilityResolution>();
        for (int index = 0; index < 65; index++) actions.add(result(session));
        session.resolution().enqueueResolutions(actions, DeathCause.ABILITY);

        session.beginGameEnd();
        assertFalse(session.historySealed());
        session.advanceTerminalPreparation(session.sampledServerTick());
        assertEquals(64, session.ledger().facts(ActionResolutionRecord.class).size());

        session.advanceTerminalPreparation(session.sampledServerTick() + 1);
        assertTrue(session.historySealed());
        assertEquals(65, session.ledger().facts(ActionResolutionRecord.class).size());
    }

    @Test
    void ledgerReplaysTheSameReceiptAndRefusesAConflictingFinalization() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint", "chef");
        var action = result(session);
        var context = session.factContext();
        var resolution = action.history(session, ActionResolutionStatus.NO_EFFECT, List.of());

        var committed = session.ledger().recordFact(context, resolution);
        assertSame(committed, session.ledger().recordFact(context, resolution));
        assertThrows(IllegalStateException.class, () -> session.ledger().actionResolution(context,
            action.history(session, ActionResolutionStatus.APPLIED, List.of())));
        assertEquals(resolution, onlyResolution(session));
    }

    @Test
    void terminalProjectionCommitsOrderedEvidenceAndFinishesTheOriginalActionOnce() {
        String budgetProperty = "veiled.resolution.operationsPerTick";
        String previousBudget = System.setProperty(budgetProperty, "1");
        GameSession session;
        try {
            session = TestSessionFactory.createLegacyConfiguredRoles("imp", "monk", "saint", "chef");
        } finally {
            if (previousBudget == null) System.clearProperty(budgetProperty);
            else System.setProperty(budgetProperty, previousBudget);
        }
        var demon = session.players().getFirst();
        var actor = session.players().getLast();
        var definition = RoleAbilityTestSupport.postLethalEvent("mixed_terminal", AbilityTrigger.EACH_NIGHT,
            (context, intent, output) -> {
                assertEquals(EvaluationMode.TERMINAL_INFORMATION, context.evaluationMode());
                output.causalFact(new TerminalEvidence("first"));
                output.causalFact(new RuleFact());
                output.status(new StatusApplication(actor.id(), actor.id(), CoreStatuses.POISON_PROTECTION, 1));
                output.causalFact(new RawFact());
                output.causalFact(new TerminalEvidence("second"));
                output.observe(ObservationRequest.fixed(actor.id(), InformationSubject.none(), ObservationType.COUNT_RESULT,
                    InformationValue.integer(1), InformationRecipientPolicy.ALIVE_ONLY));
                return true;
            });
        var ability = session.newAbilityInstance(actor, definition);
        PlayerTestAccess.addAbility(actor, ability);
        var reaction = RoleAbilityTestSupport.postLethalEvent("terminal_reaction", AbilityTrigger.ON_ABILITY_RESOLVED,
            (context, intent, output) -> { throw new AssertionError("Terminal projection dispatched a gameplay event"); });
        PlayerTestAccess.addAbility(actor, session.newAbilityInstance(actor, reaction));
        var executor = new AbilityExecutor(session);
        var intent = new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.NoTarget());

        assertThrows(IllegalStateException.class, executor::terminalPass);
        assertThrows(IllegalStateException.class, session.resolution()::beginTerminalEvaluation);
        demon.markDead();
        assertTrue(session.checkWinConditions());

        var token = session.resolution().beginTerminalEvaluation();
        var result = executor.beginInPass(intent, null, executor.terminalPass()).finishBlocking();
        assertEquals(1, ability.usesRemaining());
        assertThrows(IllegalArgumentException.class, () -> session.effects().beginApplication(List.of(result), DeathCause.ABILITY));
        session.resolution().commitTerminalInformation(token, List.of(result));

        assertFalse(session.resolution().stable());
        for (long tick = 1; tick <= 100 && !session.resolution().stable(); tick++) {
            int evidenceBefore = session.ledger().facts(TerminalEvidence.class).size();
            session.resolution().pumpForTick(tick);
            assertTrue(session.ledger().facts(TerminalEvidence.class).size() - evidenceBefore <= 1);
        }
        assertTrue(session.resolution().stable());
        assertEquals(1, actor.knowledge().entries().size());
        assertFalse(session.statuses().hasFlag(actor, StatusFlag.POISON_IMMUNE));
        assertTrue(session.ledger().facts(RuleFact.class).isEmpty());
        assertTrue(session.ledger().facts(RawFact.class).isEmpty());

        var history = onlyResolution(session);
        assertEquals(result.executionId(), history.executionId());
        assertEquals(ability.instanceId(), history.abilityInstanceId());
        assertEquals(ActionResolutionStatus.APPLIED, history.status());
        var effects = history.committedEffectFactIds().stream().map(id -> session.ledger().fact(id).orElseThrow().value()).toList();
        assertEquals(new TerminalEvidence("first"), effects.get(0));
        assertEquals(new TerminalEvidence("second"), effects.get(1));
        assertEquals(new TerminalInformationProjectionRecord(result.executionId(), Set.of(
            OmittedOutput.STATUSES, OmittedOutput.RULE_COMMITMENTS, OmittedOutput.UNCLASSIFIED_FACTS)), effects.get(2));
        assertInstanceOf(ObservationGeneratedRecord.class, effects.get(3));

        assertThrows(IllegalStateException.class, () -> session.resolution().commitTerminalInformation(token, List.of(result)));
        assertEquals(history, onlyResolution(session));
        assertEquals(1, actor.knowledge().entries().size());
    }

    @Test
    void terminalActionsShareLocalSuppressionAndRedirectReservations() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint", "chef");
        var demon = session.players().getFirst();
        var monk = session.players().get(1);
        var original = session.players().get(2);
        var redirected = session.players().getLast();
        var definition = session.content().ability("monk_protect");
        var ability = session.newAbilityInstance(monk, definition);
        PlayerTestAccess.addAbility(monk, ability);
        SessionTestAccess.advanceRound(session);
        demon.markDead();
        assertTrue(session.checkWinConditions());

        var context = session.factContext();
        session.ledger().causalFact(context, new SelectedRoleState.Suppression(demon.id(), monk.id(), session.round()));
        session.ledger().causalFact(context, new SelectedRoleState.Redirect(demon.id(), original.id(), redirected.id(), session.round()));
        var executor = new AbilityExecutor(session);
        var pass = executor.terminalPass();
        var intent = new AbilityIntent(monk.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(original.id()));

        assertFalse(executor.beginInPass(intent, null, pass).finishBlocking().successful());
        var firstResult = executor.beginInPass(intent, null, pass).finishBlocking();
        assertTrue(firstResult.successful());
        assertEquals(new AbilityTarget.PlayerTarget(redirected.id()), firstResult.intent().target());
        assertInstanceOf(SelectedRoleState.Redirected.class, firstResult.effects().causalFacts().getFirst());

        var secondResult = executor.beginInPass(intent, null, pass).finishBlocking();
        assertTrue(secondResult.successful());
        assertEquals(intent.target(), secondResult.intent().target());
        assertTrue(secondResult.effects().causalFacts().isEmpty());

        var gameplay = session.actions().commitments();
        assertTrue(gameplay.suppress(monk, ability));
        var rewrite = gameplay.prepareRewrite(intent, ability, session.round(), null);
        assertNotNull(rewrite);
        rewrite.finish(true, new ResolutionAccumulator());

        var laterPass = executor.beginInPass(intent, null, executor.terminalPass()).finishBlocking();
        assertTrue(laterPass.successful());
        assertEquals(intent.target(), laterPass.intent().target());
    }

    @Test
    void dudTerminalActionDoesNotSpendItsRemainingUse() {
        var session = TestSessionFactory.createLegacyConfiguredRoles("imp", "monk", "saint", "chef");
        var actor = session.players().getLast();
        var definition = RoleAbilityTestSupport.postLethalEvent("dud_terminal", AbilityTrigger.EACH_NIGHT,
            (context, intent, output) -> { throw new AssertionError("Dud ability evaluated"); });
        var ability = session.newAbilityInstance(actor, definition);
        ability.setExecutionMode(AbilityExecutionMode.DUD);
        PlayerTestAccess.addAbility(actor, ability);
        session.players().getFirst().markDead();
        assertTrue(session.checkWinConditions());

        var executor = new AbilityExecutor(session);
        var intent = new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.NoTarget());
        var pass = executor.terminalPass();
        assertTrue(executor.beginInPass(intent, null, pass).finishBlocking().successful());
        assertEquals(1, ability.usesRemaining());

        ability.consume();
        assertFalse(executor.beginInPass(intent, null, pass).finishBlocking().successful());
    }

    private record TerminalEvidence(String message) implements PassiveEvidenceFact {}
    private record RuleFact() implements RuleCommitmentFact {}
    private record RawFact() implements net.methanium.veiled.game.history.HistoryFact {}

    private static AbilityResolution immunity(GameSession session) {
        var action = result(session);
        action.effects().status(new StatusApplication(action.intent().actorId(), session.players().getLast().id(),
            CoreStatuses.POISON_PROTECTION, 1));
        return action;
    }

    private static AbilityResolution result(GameSession session) {
        var actor = session.players().getFirst();
        var ability = new AbilityInstance(AbilityRegistry.get("imp_kill"));
        return new AbilityResolution(ability, new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.NoTarget()),
            new ResolutionAccumulator(), true);
    }

    private static ActionResolutionRecord onlyResolution(GameSession session) {
        var records = session.ledger().factValues(ActionResolutionRecord.class);
        assertEquals(1, records.size());
        return records.getFirst();
    }
}
