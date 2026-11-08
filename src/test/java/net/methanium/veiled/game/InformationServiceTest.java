package net.methanium.veiled.game;

import net.methanium.veiled.game.information.InformationSubject;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;

class InformationServiceTest {
    @Test
    void immediateAndMorningDeliveryPreserveSourceAndDeliveredValue() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "monk", "monk", "monk", "imp");
        session.start();
        var player = session.players().getFirst();
        var request = ObservationRequest.fixed(player.id(), new InformationSubject.None(), ObservationType.COUNT_RESULT,
            InformationValue.integer(2), InformationRecipientPolicy.ALIVE_ONLY);
        session.information().resolve(request, DeliveryTiming.IMMEDIATE, "chef_info");
        assertEquals("chef_info", player.knowledge().entries().getFirst().source());
        var morningRequest = ObservationRequest.modifiable(player.id(), new InformationSubject.None(), ObservationType.COUNT_RESULT,
            InformationValue.integer(2), InformationRecipientPolicy.ALIVE_ONLY,
            (ignored, ignoredRequest) -> java.util.List.of(InformationValue.integer(2), InformationValue.integer(0)))
            .forcedUnreliable();
        session.information().resolve(morningRequest, DeliveryTiming.NEXT_MORNING, "empath_info");
        assertEquals(1, player.knowledge().entries().size());
        session.skipPhase();
        assertEquals("empath_info", player.knowledge().entries().getLast().source());
        assertTrue(morningRequest.domain().validatedCandidates(session, morningRequest)
            .contains(player.knowledge().entries().getLast().value()));
        assertEquals(MatchPhase.NIGHT_SELECTION, player.knowledge().entries().getLast().phase());
        assertEquals(0, player.knowledge().entries().getLast().round());
        assertTrue(player.knowledge().entries().stream().noneMatch(entry -> entry.source().equals("night_information")
            || entry.source().equals("immediate_information")));
    }

    @Test
    void missingSourceCannotProduceStoredKnowledge() {
        var session = TestSessionFactory.create(1);
        var request = ObservationRequest.fixed(session.players().getFirst().id(), new InformationSubject.None(), ObservationType.COUNT_RESULT,
            InformationValue.integer(1), InformationRecipientPolicy.ALIVE_ONLY);
        assertThrows(IllegalArgumentException.class, () -> session.information().resolve(request, DeliveryTiming.IMMEDIATE, ""));
        assertThrows(IllegalArgumentException.class, () -> session.information().resolve(request, DeliveryTiming.NEXT_MORNING, null));
        assertTrue(session.players().getFirst().knowledge().entries().isEmpty());
    }

    @Test
    void retryingOneScheduledObservationRecordsKnowledgeAndLedgerFactOnce() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "monk", "monk", "monk", "imp");
        var player = session.players().getFirst();
        var request = ObservationRequest.fixed(player.id(), new InformationSubject.None(), ObservationType.COUNT_RESULT,
            InformationValue.integer(2), InformationRecipientPolicy.ALIVE_ONLY);
        session.information().resolve(request, DeliveryTiming.NEXT_MORNING, "chef_info");
        var commitment = (net.methanium.veiled.game.schedule.ScheduledObservation) session.schedule().pending().getFirst();

        session.information().deliverStoredOnce(commitment.commitmentId(), commitment.observation());
        session.information().deliverStoredOnce(commitment.commitmentId(), commitment.observation());
        session.schedule().deliverMorning(1);

        assertEquals(1, player.knowledge().entries().size());
        assertEquals(1, session.ledger().observations().size());
        assertTrue(session.schedule().pending().isEmpty());
    }
}
