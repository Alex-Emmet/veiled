package net.methanium.veiled.game.knowledge.information.domain;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.List;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;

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

    default List<InformationValue> validatedUnreliableCandidates(GameSession session, ObservationRequest request) {
        return validatedCandidates(session, request);
    }

}
