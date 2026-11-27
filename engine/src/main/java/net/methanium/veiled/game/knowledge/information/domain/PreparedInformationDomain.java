package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.delivery.InformationModificationPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.value.InformationValueType;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;

public final class PreparedInformationDomain {
    private record Binding(
            UUID observer,
            InformationSubject subject,
            ObservationType type,
            InformationValue truth,
            InformationRecipientPolicy recipientPolicy,
            InformationModificationPolicy modificationPolicy) {
        static Binding from(ObservationRequest request) {
            return new Binding(request.observer(), request.subject(), request.type(),
                request.mechanicalValue(), request.recipientPolicy(),
                request.modificationPolicy());
        }
    }

    private final UUID matchId;
    private final Binding binding;
    private final DomainInputs inputs;
    private final InformationCandidateSet candidates;
    private final PreparedInformationDomain packetInner;
    private final boolean legacyValidation;

    private PreparedInformationDomain(UUID matchId, ObservationRequest request,
            DomainInputs inputs, List<InformationValue> values) {
        this(matchId, request, inputs, new InformationCandidateSet(values));
    }

    PreparedInformationDomain(UUID matchId, ObservationRequest request, DomainInputs inputs,
            InformationCandidateSet candidates) {
        this(matchId, request, inputs, candidates, null, false);
    }

    private PreparedInformationDomain(UUID matchId, ObservationRequest request, DomainInputs inputs,
            InformationCandidateSet candidates, PreparedInformationDomain packetInner, boolean legacyValidation) {
        this.matchId = Objects.requireNonNull(matchId);
        this.binding = Binding.from(request);
        this.inputs = inputs;
        this.candidates = candidates;
        this.packetInner = packetInner;
        this.legacyValidation = legacyValidation;
    }

    public static PreparedInformationDomain fromInputs(UUID matchId,
            ObservationRequest request, DomainInputs inputs) {
        return fromCompletedInputs(matchId, request, inputs, inputs.enumerate());
    }

    public static PreparedInformationDomain fromCompletedInputs(UUID matchId, ObservationRequest request,
            DomainInputs inputs, List<InformationValue> values) {
        return beginValidation(matchId, request, Objects.requireNonNull(inputs), values).finishBlocking();
    }

    public PreparedInformationDomain packetInner() {
        return packetInner;
    }

    public ExactWork<PreparedInformationDomain> beginPacketProjection(ObservationRequest request, ReceivedInformationValue template,
            PreparedInformationDomain previous) {
        if (previous != null && previous.packetInner == this && previous.binding.equals(Binding.from(request))) {
            return ExactWork.completed(previous);
        }
        var source = candidates.packet(template);
        if (!request.mechanicalValue().equals(source.present(binding.truth()))) {
            throw new IllegalStateException("Projected information domain excludes truth");
        }
        var projected = new PreparedInformationDomain(matchId, request, null, new InformationCandidateSet(source), this, false);
        if (!legacyValidation) return ExactWork.completed(projected);

        boolean[] found = {false};
        return ExactWork.forEach(candidates.asList(), value -> {
            if (value.type() == InformationValueType.RECEIVED_INFORMATION) {
                throw new IllegalArgumentException("Received information cannot contain another received-information packet");
            }
            if (!found[0]) found[0] = binding.truth().equals(value);
        }).map(ignored -> {
            if (!found[0]) throw new IllegalStateException("Projected information domain excludes truth");
            return projected;
        });
    }

    static ExactWork<PreparedInformationDomain> beginValidation(UUID matchId, ObservationRequest request,
            List<InformationValue> values) {
        return beginValidation(matchId, request, null, values);
    }

    static ExactWork<PreparedInformationDomain> beginValidation(UUID matchId, ObservationRequest request,
            DomainInputs inputs, List<InformationValue> values) {
        var truth = request.mechanicalValue();
        return new ExactWork<>() {
            private SegmentedList.Builder<InformationValue> copy = values instanceof SegmentedList<?>
                ? null : new SegmentedList.Builder<>();
            private int offset;
            private boolean truthPresent;
            private boolean cancelled;
            private PreparedInformationDomain completed;

            @Override
            public boolean advance(ResolutionWorkBudget budget) {
                if (cancelled) throw new IllegalStateException("Cancelled information domain validation");
                if (completed != null) return true;
                if (values.isEmpty()) throw new IllegalStateException("Information domain contains no values");
                while (offset < values.size()) {
                    if (!budget.trySpend()) return false;
                    var value = Objects.requireNonNull(values.get(offset++));
                    if (value.type() != truth.type()) throw new IllegalStateException("Information domain contains mixed value types");
                    if (!truthPresent) truthPresent = truth.equals(value);
                    if (copy != null) copy.add(value);
                }
                if (!truthPresent) throw new IllegalStateException("Information domain excludes truth");
                completed = new PreparedInformationDomain(matchId, request, inputs, copy == null ? values : copy.seal());
                copy = null;
                return true;
            }

            @Override
            public PreparedInformationDomain completedValue() {
                if (completed == null || cancelled) throw new IllegalStateException("Information domain validation is incomplete");
                return completed;
            }

            @Override
            public void cancel() {
                cancelled = true;
                copy = null;
                completed = null;
            }
        };
    }

    // The caller has invoked the original provider's validation hook.
    public static PreparedInformationDomain fromValidatedLegacy(UUID matchId,
            ObservationRequest request, List<InformationValue> values) {
        return new PreparedInformationDomain(matchId, request, null, new InformationCandidateSet(values), null, true);
    }

    public boolean reusable(UUID currentMatchId, ObservationRequest request,
            DomainInputs currentInputs) {
        return inputs != null
            && matchId.equals(currentMatchId)
            && binding.equals(Binding.from(request))
            && inputs.equals(currentInputs);
    }

    public InformationCandidateSet candidates() {
        return candidates;
    }

    public List<InformationValue> values() {
        return candidates.asList();
    }

    public static List<InformationValue> validateValues(ObservationRequest request,
            List<InformationValue> candidates) {
        List<InformationValue> values = List.copyOf(candidates);
        if (values.isEmpty()) {
            throw new IllegalStateException("Information domain contains no values");
        }
        var type = request.mechanicalValue().type();
        if (values.stream().anyMatch(value -> value.type() != type)) {
            throw new IllegalStateException("Information domain contains mixed value types");
        }
        if (!values.contains(request.mechanicalValue())) {
            throw new IllegalStateException("Information domain excludes truth");
        }
        return values;
    }
}
