package net.methanium.veiled.game.session;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import net.methanium.veiled.server.runtime.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.game.content.core.abilities.information.JugglerInformation;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.roles.state.SelectedRoleState;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.TerminalCancellationRecord;
import net.methanium.veiled.game.history.action.TerminalInformationProjectionRecord;
import net.methanium.veiled.game.history.information.ObservationDeliveryRecord;
import net.methanium.veiled.game.history.information.ObservationGeneratedRecord;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.history.semantics.PassiveEvidenceFact;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.*;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.action.ActionMutationCatalogue;
import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.game.mechanics.effect.ScheduledLethalEffect;
import net.methanium.veiled.game.mechanics.status.StatusInstance;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import org.junit.jupiter.api.Test;

class TerminalNightInformationTest {
    @Test
    void terminalNightDeliversEligibleFortuneTellerReading() {
        runTerminalNight();
    }

    @Test void terminalInformationResumesThroughTheLifecycleWithOneCandidatePerTick() {
        String key = "veiled.resolution.candidatesPerTick";
        String previous = System.getProperty(key);
        try { System.setProperty(key, "1"); runTerminalNight(); }
        finally { if (previous == null) System.clearProperty(key); else System.setProperty(key, previous); }
    }

    @Test
    void endedLifeInvalidatesGenerationAndSettlesDelayedDelivery() {
        var session = ExpandedRoleTestSupport.session("juggler", "chef", "imp");
        var juggler = session.players().getFirst();
        var life = net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(juggler);
        var validity = new net.methanium.veiled.game.knowledge.information.delivery.InformationValidity.SameLivingLife(life);
        var request = net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest.modifiable(
            juggler.id(), net.methanium.veiled.game.knowledge.information.value.InformationSubject.none(),
            net.methanium.veiled.game.knowledge.information.delivery.ObservationType.COUNT_RESULT,
            net.methanium.veiled.game.knowledge.information.value.InformationValue.integer(1),
            net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy.ALIVE_ONLY,
            (game, observation) -> { throw new AssertionError("Invalid observation generated candidates"); })
            .withValidity(validity).forcedUnreliable();
        var observation = new net.methanium.veiled.game.knowledge.information.delivery.Observation(
            net.methanium.veiled.game.knowledge.information.delivery.ObservationType.COUNT_RESULT, juggler.id(),
            net.methanium.veiled.game.knowledge.information.value.InformationSubject.none(),
            net.methanium.veiled.game.knowledge.information.value.InformationValue.integer(1),
            net.methanium.veiled.game.knowledge.information.value.InformationValue.integer(1),
            net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy.ALIVE_ONLY,
            session.round(), session.phase(), "juggler_result", false,
            net.methanium.veiled.game.knowledge.information.delivery.InformationProvenance.empty()).withValidity(validity);
        var commitment = java.util.UUID.randomUUID();
        juggler.markDead();
        juggler.revive();
        long before = session.ledger().latestFactId();
        assertEquals(net.methanium.veiled.game.knowledge.information.delivery.InformationGeneration.INVALIDATED,
            session.information().resolve(request, net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming.IMMEDIATE,
                "juggler_result"));
        session.information().deliverStoredOnce(commitment, observation);
        session.information().deliverStoredOnce(commitment, observation.withValidity(
            new net.methanium.veiled.game.knowledge.information.delivery.InformationValidity.Always()));
        assertTrue(juggler.knowledge().entries().isEmpty());
        assertTrue(session.ledger().timeline().stream().filter(fact -> fact.id() > before).noneMatch(fact ->
            fact.value() instanceof net.methanium.veiled.game.history.information.ObservationGeneratedRecord
                || fact.value() instanceof net.methanium.veiled.game.history.information.ObservationDeliveryRecord));
    }

    @Test
    void generatedJugglerReportDoesNotDeliverAfterDeathAndRevival() {
        var session = ExpandedRoleTestSupport.session("juggler", "chef", "imp");
        var juggler = session.players().getFirst();
        var request = net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest.fixed(
            juggler.id(), net.methanium.veiled.game.knowledge.information.value.InformationSubject.none(),
            net.methanium.veiled.game.knowledge.information.delivery.ObservationType.COUNT_RESULT,
            net.methanium.veiled.game.knowledge.information.value.InformationValue.integer(1),
            net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy.ALIVE_ONLY)
            .withValidity(new net.methanium.veiled.game.knowledge.information.delivery.InformationValidity.SameLivingLife(
                net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(juggler)));
        assertEquals(net.methanium.veiled.game.knowledge.information.delivery.InformationGeneration.GENERATED,
            session.information().resolve(request, net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming.NEXT_MORNING,
                "juggler_result"));
        juggler.markDead();
        juggler.revive();
        session.schedule().deliverMorning(session.round() + 1);
        session.schedule().deliverMorning(session.round() + 1);
        assertTrue(juggler.knowledge().entries().isEmpty());
        assertEquals(1, session.ledger().timeline().stream().filter(fact ->
            fact.value() instanceof net.methanium.veiled.game.history.information.ObservationCancellationRecord).count());
    }

    @Test
    void jugglerSubmissionDoesNotBecomeValidAfterRevival() {
        var session = ExpandedRoleTestSupport.session("juggler", "chef", "imp");
        var juggler = session.players().getFirst();
        var ability = ability(juggler, "juggler_result");
        juggler.role().memory().set(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.JUGGLER_SUBMISSION,
            new net.methanium.veiled.game.content.core.abilities.information.JugglerInformation.Submission(
                java.util.List.of(new net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess(
                    session.players().get(1).id(), "chef")),
                net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(juggler), true));
        var context = new net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext(
            session, juggler, ability, null);
        assertTrue(ability.definition().availabilityRule().available(context));
        var result = ExpandedRoleTestSupport.resolve(session, 0, "juggler_result", new AbilityTarget.NoTarget());
        assertTrue(result.effects().observations().getFirst().forceUnreliable());
        juggler.markDead();
        juggler.revive();
        assertFalse(ability.definition().availabilityRule().available(context));
    }

    @Test
    void terminalNightKeepsJugglerMemoryAndPotentialManEvidenceAndHonorsCommittedDelivery() {
        var session = ExpandedRoleTestSupport.session("juggler", "mimic", "fortune_teller", "collector", "censor", "potential_man_villager");
        var juggler = session.players().getFirst();
        var demon = session.players().get(1);
        var teller = session.players().get(2);
        var collector = session.players().get(3);
        var censor = session.players().get(4);
        var potentialMan = session.players().getLast();
        startLaterNight(session);

        var submission = new JugglerInformation.Submission(List.of(new PlayerRoleGuess(teller.id(), "fortune_teller")),
            LifeBoundary.capture(juggler), false);
        juggler.role().memory().set(CoreMemoryKeys.JUGGLER_SUBMISSION, submission);
        select(session, demon, "mimic_kill", new AbilityTarget.PlayerTarget(demon.id()));
        select(session, teller, "fortune_teller_info", ExpandedRoleTestSupport.pair(session, 1, 3));
        select(session, collector, "collector_copy", new AbilityTarget.PlayerTarget(juggler.id()));
        select(session, censor, "censor_choose", new AbilityTarget.PlayerTarget(teller.id()));

        var terminal = new AtomicReference<TerminalState>();
        try (var capture = session.ledger().captureFacts(id -> {
            if (session.ledger().fact(id).orElseThrow().value() instanceof MatchOutcomeRecord)
                terminal.set(TerminalState.capture(session));
        })) {
            finishNight(session);
        }

        assertNotNull(terminal.get());
        assertEquals(terminal.get(), TerminalState.capture(session));
        assertEquals(submission, juggler.role().memory().get(CoreMemoryKeys.JUGGLER_SUBMISSION).orElseThrow());
        assertTrue(juggler.role().memory().get(CoreMemoryKeys.JUGGLER_RESULT_RESOLVED).isEmpty());
        assertEquals(List.of("juggler_result"), juggler.knowledge().entries().stream().map(KnowledgeEntry::source).toList());
        assertEquals(List.of("collector_copy/juggler_result"), collector.knowledge().entries().stream().map(KnowledgeEntry::source).toList());
        assertEquals(1, session.ledger().facts(SelectedRoleState.ObservationCopied.class).size());
        assertEquals(List.of("potential_man_info"), potentialMan.knowledge().entries().stream().map(KnowledgeEntry::source).toList());

        var resolution = session.ledger().factValues(ActionResolutionRecord.class).stream()
            .filter(value -> value.abilityId().equals("potential_man_info")).findFirst().orElseThrow();
        var evidence = resolution.committedEffectFactIds().stream()
            .map(id -> session.ledger().fact(id).orElseThrow().value()).toList();
        assertInstanceOf(PassiveEvidenceFact.class, evidence.getFirst());
        assertInstanceOf(ObservationGeneratedRecord.class, evidence.getLast());
        var jugglerProjection = session.ledger().factValues(TerminalInformationProjectionRecord.class).getFirst();
        assertEquals(Set.of(TerminalInformationProjectionRecord.OmittedOutput.ROLE_MEMORY), jugglerProjection.omittedOutputs());

        assertTrue(teller.knowledge().entries().isEmpty());
        assertTrue(session.ledger().factValues(ObservationGeneratedRecord.class).stream()
            .anyMatch(value -> value.observation().observer().equals(teller.id())));
        assertTrue(session.ledger().factValues(TerminalCancellationRecord.class).stream()
            .anyMatch(value -> value.kind().equals("scheduled_observation") && value.dueRound() == session.round() + 2));
    }

    @Test
    void terminalMutationKeepsTheOriginalDecisionAndDeliversTheReplacementReadingWithoutSpendingAUse() {
        var config = TestSessionFactory.fastConfig();
        config.setRoleRule("potentialMutationDenominator", "1");
        var content = TestSessionFactory.initializeCoreContent();
        var roleIds = List.of("soldier", "empath", "chef", "virgin");
        var ids = List.of(new UUID(0, 1), new UUID(0, 2), new UUID(0, 3), new UUID(0, 4));
        var roles = roleIds.stream().map(content::role).toList();
        var assignments = Map.of(ids.get(0), roles.get(0), ids.get(1), roles.get(1), ids.get(2), roles.get(2), ids.get(3), roles.get(3));
        var counts = new RosterCounts(4, 0, 0, 0);
        var rolePool = Set.of("soldier", "empath", "chef", "virgin", "ravenkeeper");
        var session = TestSessionFactory.create(MatchId.create(), config.build(), new RosterConfiguration(counts, rolePool),
            ids, TestSessionFactory.testMap(ids.size()), new RoleRoster(assignments, roles, counts));
        assignments.forEach((id, role) -> ExpandedRoleTestSupport.assign(session, session.player(id), role));
        var actor = session.player(ids.getFirst());
        var demon = session.player(ids.getLast());
        ExpandedRoleTestSupport.assign(session, actor, content.role("potential_man_burdener"));
        ExpandedRoleTestSupport.assign(session, demon, content.role("imp"));
        var selected = new AbilityDefinition("test_terminal_selection", "test", "test", AbilityTrigger.ACTIVE_NIGHT,
            ActionWindow.NIGHT, ResolutionTiming.NIGHT_END, ResolutionStep.INFORMATION, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_RESOLUTION_ATTEMPT, UseResetPolicy.NEVER, OwnerLifePolicy.ALIVE_ONLY,
            PendingActionDeathPolicy.CANCEL_ON_DEATH, 1,
            TargetRules.NONE, (context, intent, output) -> { throw new AssertionError("Expected the Empath replacement"); });
        var ability = session.newAbilityInstance(actor, selected);
        PlayerTestAccess.addAbility(actor, ability);
        startLaterNight(session);

        select(session, actor, selected.id(), new AbilityTarget.NoTarget());
        select(session, demon, "imp_kill", new AbilityTarget.PlayerTarget(demon.id()));
        finishNight(session);

        assertEquals(1, ability.usesRemaining());
        var decision = session.ledger().abilityDecisions().stream().filter(value ->
            value.abilityInstanceId().equals(ability.instanceId()) && value.kind() == AbilityDecisionRecord.DecisionKind.SELECTED)
            .findFirst().orElseThrow(() -> new AssertionError("The original night action did not lock"));
        var resolution = session.ledger().factValues(ActionResolutionRecord.class).stream().filter(value ->
            value.executionId().equals(decision.executionId())).findFirst().orElseThrow();
        assertEquals(selected.id(), resolution.abilityId());
        var mutation = resolution.committedEffectFactIds().stream()
            .map(id -> session.ledger().fact(id).orElseThrow().value())
            .filter(ActionMutationCatalogue.MutationFact.class::isInstance)
            .map(ActionMutationCatalogue.MutationFact.class::cast).findFirst().orElseThrow();
        assertEquals(selected.id(), mutation.originalAbility());
        assertEquals("empath_info", mutation.mutatedAbility());
        var delivery = session.ledger().factValues(ObservationDeliveryRecord.class).stream()
            .filter(value -> value.observation().observer().equals(actor.id())).findFirst().orElseThrow();
        assertEquals(decision.executionId(), delivery.executionId());
        assertEquals("empath_info", delivery.observation().sourceAbilityId());
        assertTrue(delivery.terminal());
    }

    private record TerminalState(GameOutcome outcome, List<PlayerState> players, List<RuleCommitmentFact> commitments,
            List<ScheduledLethalEffect> scheduledLethals) {
        static TerminalState capture(GameSession session) {
            return new TerminalState(session.outcome(), session.playersBySeat().stream().map(PlayerState::capture).toList(),
                List.copyOf(session.ledger().factValues(RuleCommitmentFact.class)), session.committedEffects().scheduledLethals());
        }
    }

    private record PlayerState(int roleGeneration, long lifeRevision, boolean alive, Team team,
            List<StatusInstance> statuses, List<Integer> uses) {
        static PlayerState capture(GamePlayer player) {
            return new PlayerState(player.roleGeneration(), player.lifeRevision(), player.alive(), player.effectiveTeam(),
                List.copyOf(player.statuses()), player.abilities().stream().map(AbilityInstance::usesRemaining).toList());
        }
    }

    private void runTerminalNight() {
        var session = ExpandedRoleTestSupport.session("fortune_teller", "imp", "chef", "monk");
        var teller = session.players().get(0);
        var demon = session.players().get(1);
        startLaterNight(session);
        var reading = ability(teller, "fortune_teller_info");
        var kill = ability(demon, "imp_kill");
        var pair = new AbilityTarget.PlayerListTarget(
            java.util.List.of(session.players().get(1).id(), session.players().get(2).id()));
        session.actions().select(teller.id(), reading.instanceId(), pair);
        session.actions().select(demon.id(), kill.instanceId(),
            new AbilityTarget.PlayerTarget(session.players().get(2).id()));
        finishNight(session);

        assertNotNull(session.outcome());
        assertEquals(1, teller.knowledge().entries().size());
        assertEquals("fortune_teller_info", teller.knowledge().entries().getFirst().source());
        var decision = session.ledger().abilityDecisions().stream()
            .filter(value -> value.abilityInstanceId().equals(reading.instanceId())).findFirst().orElseThrow();
        var delivery = session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(net.methanium.veiled.game.history.information.ObservationDeliveryRecord.class::isInstance)
            .map(net.methanium.veiled.game.history.information.ObservationDeliveryRecord.class::cast)
            .filter(value -> value.observation().observer().equals(teller.id())).findFirst().orElseThrow();
        assertEquals(decision.executionId(), delivery.executionId());
        assertTrue(delivery.terminal());
        assertTrue(delivery.generationFactId() > 0);
        assertEquals(teller.knowledge().entries().getFirst().value(), delivery.observation().deliveredValue());
    }

    private static void startLaterNight(GameSession session) {
        SessionTestAccess.beginLaterNight(session, 0);
        for (int tick = 1; tick < 100 && !session.resolution().stable(); tick++) session.resolution().pumpForTick(tick);
        assertTrue(session.resolution().stable());
    }

    private static void select(GameSession session, GamePlayer owner, String abilityId, AbilityTarget target) {
        session.actions().select(owner.id(), ability(owner, abilityId).instanceId(), target);
    }

    private static void finishNight(GameSession session) {
        session.actions().forceResolveNightDecisions();
        session.collectiveNightActions().forceResolveUnresolved();

        for (int tick = 100; tick <= 1000 && session.phase() != MatchPhase.GAME_END; tick++) {
            session.tick(tick);
            if (session.resolution().evaluating()) {
                assertFalse(session.resolution().stable());
                assertThrows(net.methanium.veiled.game.session.error.GameRuleException.class, session::requirePlayerInputs);
            }
        }
        assertEquals(MatchPhase.GAME_END, session.phase());

    }

    private static AbilityInstance ability(GamePlayer player, String abilityId) {
        return player.abilities().stream().filter(instance -> instance.definition().id().equals(abilityId))
            .findFirst().orElseThrow();
    }
}
