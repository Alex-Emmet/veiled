package net.methanium.veiled.game.information;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.game.knowledge.information.value.InformationSubject;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomain;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;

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
        InformationDomain domain = net.methanium.veiled.game.knowledge.information.domain.InformationDomains.booleans(true, true);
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
