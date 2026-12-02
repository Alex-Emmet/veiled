package net.methanium.veiled.game.knowledge.information.delivery;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;


import java.util.UUID;
import java.util.List;
import net.methanium.veiled.game.knowledge.information.domain.InformationCandidateSet;
import net.methanium.veiled.game.session.state.MatchPhase;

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
    InformationCandidateSet candidates,
    net.methanium.veiled.game.history.action.ActionExecutionId executionId,
    long generationFactId,
    InformationValidity validity
) implements net.methanium.veiled.game.history.HistoryFact {
    public Observation {
        java.util.Objects.requireNonNull(subject);
        java.util.Objects.requireNonNull(validity);
        java.util.Objects.requireNonNull(candidates);
    }

    public Observation(ObservationType type, UUID observer, InformationSubject subject,
            InformationValue mechanicalValue, InformationValue deliveredValue, InformationRecipientPolicy recipientPolicy,
            int sourceRound, MatchPhase sourcePhase, String sourceAbilityId, boolean unreliable,
            InformationProvenance provenance, List<InformationValue> plausibleValues,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId, long generationFactId) {
        this(type, observer, subject, mechanicalValue, deliveredValue, recipientPolicy, sourceRound, sourcePhase,
            sourceAbilityId, unreliable, provenance, new InformationCandidateSet(plausibleValues), executionId, generationFactId, new InformationValidity.Always());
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

    public List<InformationValue> plausibleValues() {
        return candidates.asList();
    }

    public Observation withValidity(InformationValidity value) {
        return new Observation(type, observer, subject, mechanicalValue, deliveredValue, recipientPolicy, sourceRound,
            sourcePhase, sourceAbilityId, unreliable, provenance, candidates, executionId, generationFactId, value);
    }

    public Observation withDeliveredValue(InformationValue newValue) {
        return new Observation(type, observer, subject, mechanicalValue, newValue, recipientPolicy, sourceRound, sourcePhase,
            sourceAbilityId, unreliable, provenance, candidates, executionId, generationFactId, validity);
    }

    public Observation withSourceAbility(String abilityId, boolean isUnreliable) {
        return new Observation(type, observer, subject, mechanicalValue, deliveredValue, recipientPolicy, sourceRound,
            sourcePhase, abilityId, isUnreliable, provenance, candidates, executionId, generationFactId, validity);
    }

    public Observation withProvenance(InformationProvenance value) {
        return new Observation(type, observer, subject, mechanicalValue, deliveredValue, recipientPolicy, sourceRound,
            sourcePhase, sourceAbilityId, unreliable, value, candidates, executionId, generationFactId, validity);
    }

    public Observation withCorrelation(net.methanium.veiled.game.history.action.ActionExecutionId id, long factId) {
        return new Observation(type, observer, subject, mechanicalValue, deliveredValue, recipientPolicy, sourceRound,
            sourcePhase, sourceAbilityId, unreliable, provenance, candidates, id, factId, validity);
    }
}
