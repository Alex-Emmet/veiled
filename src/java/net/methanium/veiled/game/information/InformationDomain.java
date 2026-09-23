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
        if (!values.contains(request.trueValue())) {
            throw new IllegalStateException("Information domain does not contain truthful value: " + request.trueValue());
        }
        var type = request.trueValue().type();
        if (values.stream().anyMatch(value -> value.type() != type)) {
            throw new IllegalStateException("Information domain contains mixed value types");
        }
        return values;
    }

    default InformationValue sample(GameSession session, ObservationRequest request) {
        return session.random().choose(validatedCandidates(session, request));
    }
}
