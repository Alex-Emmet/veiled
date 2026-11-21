package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.delivery.InformationModificationPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;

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
    private final List<InformationValue> values;

    private PreparedInformationDomain(UUID matchId, ObservationRequest request,
            DomainInputs inputs, List<InformationValue> values) {
        this.matchId = Objects.requireNonNull(matchId);
        this.binding = Binding.from(request);
        this.inputs = inputs;
        this.values = List.copyOf(values);
    }

    public static PreparedInformationDomain fromInputs(UUID matchId,
            ObservationRequest request, DomainInputs inputs) {
        return fromCompletedInputs(matchId, request, inputs, inputs.enumerate());
    }

    public static PreparedInformationDomain fromCompletedInputs(UUID matchId, ObservationRequest request,
            DomainInputs inputs, List<InformationValue> values) {
        return new PreparedInformationDomain(matchId, request, Objects.requireNonNull(inputs),
            validateValues(request, values));
    }

    // The caller has invoked the original provider's validation hook.
    public static PreparedInformationDomain fromValidatedLegacy(UUID matchId,
            ObservationRequest request, List<InformationValue> values) {
        return new PreparedInformationDomain(matchId, request, null, values);
    }

    public boolean reusable(UUID currentMatchId, ObservationRequest request,
            DomainInputs currentInputs) {
        return inputs != null
            && matchId.equals(currentMatchId)
            && binding.equals(Binding.from(request))
            && inputs.equals(currentInputs);
    }

    public List<InformationValue> values() {
        return values;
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
