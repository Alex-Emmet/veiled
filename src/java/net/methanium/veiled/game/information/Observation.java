package net.methanium.veiled.game.information;

import java.util.UUID;
import net.methanium.veiled.game.MatchPhase;

public record Observation(
    ObservationType type,
    UUID observer,
    UUID target,

    InformationValue trueValue,
    InformationValue deliveredValue,
    InformationRecipientPolicy recipientPolicy,
    int sourceRound,
    MatchPhase sourcePhase
) {
    public Observation(ObservationType type, UUID observer, UUID target,
            String trueValue, String deliveredValue) {
        this(type, observer, target, InformationValue.text(trueValue), InformationValue.text(deliveredValue),
            InformationRecipientPolicy.ALIVE_ONLY, 0, MatchPhase.STARTING);
    }

    public Observation(ObservationType type, UUID observer, UUID target,
            InformationValue trueValue, InformationValue deliveredValue) {
        this(type, observer, target, trueValue, deliveredValue,
            InformationRecipientPolicy.ALIVE_ONLY, 0, MatchPhase.STARTING);
    }

    public Observation(ObservationType type, UUID observer, UUID target,
            InformationValue trueValue, InformationValue deliveredValue,
            InformationRecipientPolicy recipientPolicy) {
        this(type, observer, target, trueValue, deliveredValue, recipientPolicy, 0, MatchPhase.STARTING);
    }

    public Observation withDeliveredValue(InformationValue newValue) {
        return new Observation(type, observer, target, trueValue, newValue, recipientPolicy, sourceRound, sourcePhase);
    }
}
