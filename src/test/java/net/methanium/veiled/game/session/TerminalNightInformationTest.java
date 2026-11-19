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

    private void runTerminalNight() {
        var session = ExpandedRoleTestSupport.session("fortune_teller", "imp", "chef", "monk");
        var teller = session.players().get(0);
        var demon = session.players().get(1);
        SessionTestAccess.beginLaterNight(session, 0);

        for (int tick = 1; tick < 100 && !session.resolution().stable(); tick++) session.resolution().pumpForTick(tick);
        assertTrue(session.resolution().stable());
        var reading = ability(teller, "fortune_teller_info");
        var kill = ability(demon, "imp_kill");
        var pair = new AbilityTarget.PlayerListTarget(
            java.util.List.of(session.players().get(1).id(), session.players().get(2).id()));
        session.actions().select(teller.id(), reading.instanceId(), pair);
        session.actions().select(demon.id(), kill.instanceId(),
            new AbilityTarget.PlayerTarget(session.players().get(2).id()));
        session.actions().forceResolveNightDecisions();

        for (int tick = 100; tick <= 1000 && session.phase() != MatchPhase.GAME_END; tick++) {
            session.tick(tick);
            if (session.resolution().evaluating()) {
                assertFalse(session.resolution().stable());
                assertThrows(net.methanium.veiled.game.session.error.GameRuleException.class, session::requirePlayerInputs);
            }
        }
        assertEquals(MatchPhase.GAME_END, session.phase());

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

    private static net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance ability(
            net.methanium.veiled.game.participant.player.GamePlayer player, String abilityId) {
        return player.abilities().stream().filter(instance -> instance.definition().id().equals(abilityId))
            .findFirst().orElseThrow();
    }
}
