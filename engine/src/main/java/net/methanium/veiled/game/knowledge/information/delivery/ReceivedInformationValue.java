package net.methanium.veiled.game.knowledge.information.delivery;

import net.methanium.veiled.game.knowledge.information.value.*;

import java.util.UUID;

public record ReceivedInformationValue(UUID recipient, ObservationType originalType,
        InformationSubject originalSubject, InformationValue deliveredValue, String sourceId) {
    public ReceivedInformationValue {
        java.util.Objects.requireNonNull(recipient);
        java.util.Objects.requireNonNull(originalType);
        java.util.Objects.requireNonNull(originalSubject);
        java.util.Objects.requireNonNull(deliveredValue);
        java.util.Objects.requireNonNull(sourceId);
        if (deliveredValue.type() == InformationValueType.RECEIVED_INFORMATION)
            throw new IllegalArgumentException("Received information cannot contain another received-information packet");
    }
}
