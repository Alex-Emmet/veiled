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
    InformationModificationPolicy modificationPolicy,
    MisinformationRule misinformationRule,
    boolean forceMisinformation
) {
    public ObservationRequest(UUID observer, UUID subject, ObservationType type,
            InformationRecipientPolicy recipientPolicy) {
        this(observer, subject, type, null, recipientPolicy, InformationModificationPolicy.MODIFIABLE, null, false);
    }

    public ObservationRequest(UUID observer, UUID subject, ObservationType type) {
        this(observer, subject, type, null, InformationRecipientPolicy.ALIVE_ONLY,
            InformationModificationPolicy.MODIFIABLE, null, false);
    }

    public ObservationRequest(UUID observer, UUID subject, ObservationType type, InformationValue trueValue,
            InformationRecipientPolicy recipientPolicy) {
        this(observer, subject, type, trueValue, recipientPolicy, InformationModificationPolicy.MODIFIABLE, null, false);
    }

    public ObservationRequest(UUID observer, UUID subject, ObservationType type, InformationValue trueValue,
            InformationRecipientPolicy recipientPolicy, InformationModificationPolicy modificationPolicy) {
        this(observer, subject, type, trueValue, recipientPolicy, modificationPolicy, null, false);
    }

    public UUID target() { return subject; }

    public ObservationRequest forcedMisinformation() {
        return new ObservationRequest(observer, subject, type, trueValue, recipientPolicy, modificationPolicy,
            misinformationRule, true);
    }
}
