package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.session.state.GameSession;

@FunctionalInterface
public interface InformationDomain {
    List<InformationValue> candidates(GameSession session, ObservationRequest request);

    default List<InformationValue> validatedCandidates(GameSession session, ObservationRequest request) {
        return PreparedInformationDomain.validateValues(request, candidates(session, request));
    }

    default List<InformationValue> validatedUnreliableCandidates(GameSession session, ObservationRequest request) {
        return validatedCandidates(session, request);
    }

    default PreparedInformationDomain prepare(GameSession session, ObservationRequest request,
            PreparedInformationDomain previous) {
        // Legacy providers retain their validation hooks and late-state behavior.
        return PreparedInformationDomain.fromValidatedLegacy(session.matchId().value(), request,
            validatedCandidates(session, request));
    }

    default ExactWork<PreparedInformationDomain> beginPreparation(GameSession session, ObservationRequest request,
            PreparedInformationDomain previous) {
        return ExactWork.once(() -> prepare(session, request, previous));
    }

    @FunctionalInterface
    interface Resumable extends InformationDomain {
        ExactWork<List<InformationValue>> beginCandidates(GameSession session, ObservationRequest request);

        @Override
        default List<InformationValue> candidates(GameSession session, ObservationRequest request) {
            return beginCandidates(session, request).finishBlocking();
        }

        @Override
        default PreparedInformationDomain prepare(GameSession session, ObservationRequest request,
                PreparedInformationDomain previous) {
            return beginPreparation(session, request, previous).finishBlocking();
        }

        @Override
        default ExactWork<PreparedInformationDomain> beginPreparation(GameSession session, ObservationRequest request,
                PreparedInformationDomain previous) {
            var match = session.matchId().value();
            return beginCandidates(session, request)
                .then(values -> PreparedInformationDomain.beginValidation(match, request, values));
        }
    }
}
