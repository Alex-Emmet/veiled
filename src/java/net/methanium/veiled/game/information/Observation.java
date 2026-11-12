package net.methanium.veiled.game.information;

import java.util.UUID;
import java.util.List;
import net.methanium.veiled.game.MatchPhase;

public record Observation(
    ObservationType type,
    UUID observer,
    InformationSubject subject,

    InformationValue mechanicalValue,
    InformationValue deliveredValue,
    InformationRecipientPolicy recipientPolicy,
    int sourceRound,
    MatchPhase sourcePhase,
    String sourceAbilityId,
    boolean unreliable,
    InformationProvenance provenance,
    List<InformationValue> plausibleValues,
    net.methanium.veiled.game.history.ActionExecutionId executionId,
    long generationFactId
) {
    public Observation {
        java.util.Objects.requireNonNull(subject);
        plausibleValues = List.copyOf(plausibleValues);
    }

    public Observation(ObservationType type, UUID observer, InformationSubject subject,
            InformationValue mechanicalValue, InformationValue deliveredValue, InformationRecipientPolicy recipientPolicy,
            int sourceRound, MatchPhase sourcePhase, String sourceAbilityId, boolean unreliable,
            InformationProvenance provenance, List<InformationValue> plausibleValues) {
        this(type, observer, subject, mechanicalValue, deliveredValue, recipientPolicy, sourceRound, sourcePhase,
            sourceAbilityId, unreliable, provenance, plausibleValues, null, 0);
    }

    public Observation(ObservationType type, UUID observer, InformationSubject subject,
            InformationValue mechanicalValue, InformationValue deliveredValue,
            InformationRecipientPolicy recipientPolicy, int sourceRound, MatchPhase sourcePhase,
            String sourceAbilityId, boolean unreliable, InformationProvenance provenance) {
        this(type, observer, subject, mechanicalValue, deliveredValue, recipientPolicy, sourceRound,
            sourcePhase, sourceAbilityId, unreliable, provenance, List.of(mechanicalValue));
    }

    public Observation(ObservationType type, UUID observer, UUID target, InformationValue mechanicalValue,
            InformationValue deliveredValue, InformationRecipientPolicy recipientPolicy, int sourceRound,
            MatchPhase sourcePhase, String sourceAbilityId, boolean unreliable) {
        this(type, observer, InformationSubject.of(target), mechanicalValue, deliveredValue, recipientPolicy, sourceRound, sourcePhase,
            sourceAbilityId, unreliable, InformationProvenance.empty());
    }
    public Observation(ObservationType type, UUID observer, UUID target,
            InformationValue mechanicalValue, InformationValue deliveredValue,
            InformationRecipientPolicy recipientPolicy, int sourceRound, MatchPhase sourcePhase) {
        this(type, observer, target, mechanicalValue, deliveredValue, recipientPolicy, sourceRound, sourcePhase, null,
            !mechanicalValue.equals(deliveredValue));
    }

    public Observation(ObservationType type, UUID observer, UUID target,
            String mechanicalValue, String deliveredValue) {
        this(type, observer, target, InformationValue.text(mechanicalValue), InformationValue.text(deliveredValue),
            InformationRecipientPolicy.ALIVE_ONLY, 0, MatchPhase.STARTING, null, !mechanicalValue.equals(deliveredValue));
    }

    public Observation(ObservationType type, UUID observer, UUID target,
            InformationValue mechanicalValue, InformationValue deliveredValue) {
        this(type, observer, target, mechanicalValue, deliveredValue,
            InformationRecipientPolicy.ALIVE_ONLY, 0, MatchPhase.STARTING, null, !mechanicalValue.equals(deliveredValue));
    }

    public Observation(ObservationType type, UUID observer, UUID target,
            InformationValue mechanicalValue, InformationValue deliveredValue,
            InformationRecipientPolicy recipientPolicy) {
        this(type, observer, target, mechanicalValue, deliveredValue, recipientPolicy, 0, MatchPhase.STARTING, null,
            !mechanicalValue.equals(deliveredValue));
    }

    public Observation withDeliveredValue(InformationValue newValue) {
        return new Observation(type, observer, subject, mechanicalValue, newValue, recipientPolicy, sourceRound, sourcePhase,
            sourceAbilityId, unreliable, provenance, plausibleValues, executionId, generationFactId);
    }

    public Observation withSourceAbility(String abilityId, boolean isUnreliable) {
        return new Observation(type, observer, subject, mechanicalValue, deliveredValue, recipientPolicy, sourceRound,
            sourcePhase, abilityId, isUnreliable, provenance, plausibleValues, executionId, generationFactId);
    }

    public Observation withProvenance(InformationProvenance value) {
        return new Observation(type, observer, subject, mechanicalValue, deliveredValue, recipientPolicy, sourceRound,
            sourcePhase, sourceAbilityId, unreliable, value, plausibleValues, executionId, generationFactId);
    }

    public Observation withCorrelation(net.methanium.veiled.game.history.ActionExecutionId id, long factId) {
        return new Observation(type, observer, subject, mechanicalValue, deliveredValue, recipientPolicy, sourceRound,
            sourcePhase, sourceAbilityId, unreliable, provenance, plausibleValues, id, factId);
    }
}
