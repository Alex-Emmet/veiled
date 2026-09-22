package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.information.InformationDomain;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;

class InformationDysfunctionTest {
    @Test
    void unreliableInformationMayStillBeTruthful() {
        GameSession session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        InformationValue truth = InformationValue.yesNo(true);
        InformationDomain returnsTruth = (ignoredSession, request) -> java.util.List.of(request.trueValue());

        session.information().resolve(
            ObservationRequest.modifiable(player.id(), null, ObservationType.BOOLEAN_RESULT,
                truth, InformationRecipientPolicy.ALIVE_ONLY, returnsTruth).forcedUnreliable(),
            DeliveryTiming.IMMEDIATE);

        assertEquals(truth, player.knowledge().entries().getFirst().value());
    }
}
