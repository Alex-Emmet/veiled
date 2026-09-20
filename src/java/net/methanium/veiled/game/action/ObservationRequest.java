package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.information.InformationModificationPolicy;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;

public record ObservationRequest(
    UUID observer,
    UUID subject,
    ObservationType type,
    InformationValue trueValue,
    InformationRecipientPolicy recipientPolicy,
    InformationModificationPolicy modificationPolicy
) {
    public ObservationRequest(UUID observer, UUID subject, ObservationType type,
            InformationRecipientPolicy recipientPolicy) {
        this(observer, subject, type, null, recipientPolicy, InformationModificationPolicy.MODIFIABLE);
    }

    public ObservationRequest(UUID observer, UUID subject, ObservationType type) {
        this(observer, subject, type, null, InformationRecipientPolicy.ALIVE_ONLY,
            InformationModificationPolicy.MODIFIABLE);
    }

    public ObservationRequest(UUID observer, UUID subject, ObservationType type, InformationValue trueValue,
            InformationRecipientPolicy recipientPolicy) {
        this(observer, subject, type, trueValue, recipientPolicy, InformationModificationPolicy.MODIFIABLE);
    }

    public UUID target() { return subject; }
}
