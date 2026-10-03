package net.methanium.veiled.game;

import net.methanium.veiled.game.information.InformationSubject;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.information.InformationDomain;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;

class InformationDysfunctionTest {
    @Test
    void singletonUnreliableDomainDeliversTruth() {
        GameSession session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        InformationValue truth = InformationValue.yesNo(true);
        InformationDomain returnsTruth = (ignoredSession, request) -> java.util.List.of(truth);

        session.information().resolve(
            ObservationRequest.modifiable(player.id(), new InformationSubject.None(), ObservationType.BOOLEAN_RESULT,
                truth, InformationRecipientPolicy.ALIVE_ONLY, returnsTruth).forcedUnreliable(), DeliveryTiming.IMMEDIATE, "test_info");
        assertEquals(1, player.knowledge().entries().size());
        assertEquals(truth, player.knowledge().entries().getLast().value());
    }

    @Test
    void unreliableDomainContainsTruthAndAlternative() {
        GameSession session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        InformationValue truth = InformationValue.yesNo(true);
        InformationDomain domain = net.methanium.veiled.game.information.InformationDomains.booleans(true, true);
        var request = ObservationRequest.modifiable(player.id(), new InformationSubject.None(), ObservationType.BOOLEAN_RESULT,
            truth, InformationRecipientPolicy.ALIVE_ONLY, domain).forcedUnreliable();

        assertTrue(domain.validatedUnreliableCandidates(session, request).containsAll(java.util.List.of(
            InformationValue.yesNo(false), InformationValue.yesNo(true))));
    }

    @Test
    void informationDomainCannotChangeValueType() {
        GameSession session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        var request = ObservationRequest.modifiable(player.id(), new InformationSubject.None(), ObservationType.COUNT_RESULT,
            InformationValue.integer(1), InformationRecipientPolicy.ALIVE_ONLY,
            (ignoredSession, ignoredRequest) -> java.util.List.of(InformationValue.yesNo(true))).forcedUnreliable();

        assertThrows(IllegalStateException.class,
            () -> session.information().resolve(request, DeliveryTiming.IMMEDIATE, "test_info"));
    }

    @Test
    void soberModifiableObservationsAlsoValidateTheirDomains() {
        var session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        for (var values : java.util.List.<java.util.List<InformationValue>>of(
                java.util.List.of(), java.util.List.of(InformationValue.yesNo(false)),
                java.util.List.of(InformationValue.yesNo(true), InformationValue.integer(1)))) {
            var request = ObservationRequest.modifiable(player.id(), InformationSubject.none(), ObservationType.BOOLEAN_RESULT,
                InformationValue.yesNo(true), InformationRecipientPolicy.ALIVE_ONLY, (ignored, ignoredRequest) -> values);
            assertThrows(IllegalStateException.class, () -> session.information().resolve(request, DeliveryTiming.IMMEDIATE, "test_info"));
        }
        assertTrue(player.knowledge().entries().isEmpty());
    }

    @Test
    void fixedObservationCannotBeForcedUnreliable() {
        var request = ObservationRequest.fixed(UUID.randomUUID(), new InformationSubject.None(), ObservationType.CUSTOM,
            InformationValue.integer(1), InformationRecipientPolicy.ALIVE_ONLY);
        assertThrows(IllegalStateException.class, request::forcedUnreliable);
    }
}
