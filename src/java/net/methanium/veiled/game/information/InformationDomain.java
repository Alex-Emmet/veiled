package net.methanium.veiled.game.information;

import java.util.List;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.ObservationRequest;

@FunctionalInterface
public interface InformationDomain {
    List<InformationValue> candidates(GameSession session, ObservationRequest request);

    default InformationValue sample(GameSession session, ObservationRequest request) {
        List<InformationValue> values = List.copyOf(candidates(session, request));
        if (values.isEmpty()) throw new IllegalStateException("Information domain contains no values");
        if (!values.contains(request.trueValue())) {
            throw new IllegalStateException("Information domain does not contain truthful value: " + request.trueValue());
        }
        return session.random().choose(values);
    }
}
