package net.methanium.veiled.game.information;

import java.util.UUID;

public record ReceivedInformationValue(UUID recipient, ObservationType originalType,
        InformationSubject originalSubject, InformationValue deliveredValue, String sourceAbilityId) {
    public ReceivedInformationValue {
        java.util.Objects.requireNonNull(recipient);
        java.util.Objects.requireNonNull(originalType);
        java.util.Objects.requireNonNull(originalSubject);
        java.util.Objects.requireNonNull(deliveredValue);
        java.util.Objects.requireNonNull(sourceAbilityId);
        if (deliveredValue.type() == InformationValueType.RECEIVED_INFORMATION)
            throw new IllegalArgumentException("Received information cannot contain another received-information packet");
    }
}
