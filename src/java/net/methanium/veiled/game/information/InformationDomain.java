package net.methanium.veiled.game.information;

import java.util.List;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.ObservationRequest;

@FunctionalInterface
public interface InformationDomain {
    List<InformationValue> candidates(GameSession session, ObservationRequest request);

    default List<InformationValue> validatedCandidates(GameSession session, ObservationRequest request) {
        List<InformationValue> values = List.copyOf(candidates(session, request));
        if (values.isEmpty()) throw new IllegalStateException("Information domain contains no values");
        var type = request.mechanicalValue().type();
        if (values.stream().anyMatch(value -> value.type() != type)) {
            throw new IllegalStateException("Information domain contains mixed value types");
        }
        if (!values.contains(request.mechanicalValue())) {
            throw new IllegalStateException("Information domain excludes truth");
        }
        return values;
    }

    default boolean hasAlternative(GameSession session, ObservationRequest request) {
        InformationValue truth = request.mechanicalValue();
        return validatedCandidates(session, request).stream().anyMatch(value -> !value.equals(truth));
    }

    default List<InformationValue> validatedUnreliableCandidates(GameSession session, ObservationRequest request) {
        List<InformationValue> values = validatedCandidates(session, request);
        if (values.stream().noneMatch(value -> !value.equals(request.mechanicalValue()))) {
            throw new IllegalStateException("Unreliable information domain contains no alternative to the mechanical truth");
        }
        return values;
    }

    default InformationValue sample(GameSession session, ObservationRequest request) {
        return session.random().choose(validatedCandidates(session, request));
    }

    default InformationValue sampleUnreliable(GameSession session, ObservationRequest request) {
        return session.random().choose(validatedUnreliableCandidates(session, request));
    }
}
