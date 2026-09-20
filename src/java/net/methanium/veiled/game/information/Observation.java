package net.methanium.veiled.game.information;

import java.util.UUID;

public record Observation(
    ObservationType type,
    UUID observer,
    UUID target,

    InformationValue trueValue,
    InformationValue deliveredValue,
    InformationRecipientPolicy recipientPolicy
) {
    public Observation(ObservationType type, UUID observer, UUID target,
            String trueValue, String deliveredValue) {
        this(type, observer, target, InformationValue.text(trueValue), InformationValue.text(deliveredValue),
            InformationRecipientPolicy.ALIVE_ONLY);
    }

    public Observation(ObservationType type, UUID observer, UUID target,
            InformationValue trueValue, InformationValue deliveredValue) {
        this(type, observer, target, trueValue, deliveredValue,
            InformationRecipientPolicy.ALIVE_ONLY);
    }

    public Observation withDeliveredValue(InformationValue newValue) {
        return new Observation(type, observer, target, trueValue, newValue, recipientPolicy);
    }
}
