package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.session.state.GameSession;

public abstract class InputInformationDomain implements InformationDomain {
    // Subclasses override capture for bounded inputs or beginCapture for resumable inputs.
    protected DomainInputs capture(GameSession session, ObservationRequest request) {
        return beginCapture(session, request).finish();
    }

    protected ExactWork<DomainInputs> beginCapture(GameSession session, ObservationRequest request) {
        return ExactWork.once(() -> Objects.requireNonNull(capture(session, request)));
    }

    public static InputInformationDomain resumable(
            java.util.function.BiFunction<GameSession, ObservationRequest, ExactWork<DomainInputs>> capture) {
        return new InputInformationDomain() {
            @Override
            protected ExactWork<DomainInputs> beginCapture(GameSession session, ObservationRequest request) {
                return Objects.requireNonNull(capture.apply(session, request));
            }
        };
    }

    @Override
    public final List<InformationValue> candidates(
            GameSession session, ObservationRequest request) {
        return Objects.requireNonNull(capture(session, request)).enumerate();
    }

    @Override
    public final List<InformationValue> validatedCandidates(
            GameSession session, ObservationRequest request) {
        return prepare(session, request, null).values();
    }

    @Override
    public final List<InformationValue> validatedUnreliableCandidates(
            GameSession session, ObservationRequest request) {
        return validatedCandidates(session, request);
    }

    @Override
    public final PreparedInformationDomain prepare(GameSession session,
            ObservationRequest request, PreparedInformationDomain previous) {
        return beginPreparation(session, request, previous).finish();
    }

    @Override
    public final ExactWork<PreparedInformationDomain> beginPreparation(GameSession session,
            ObservationRequest request, PreparedInformationDomain previous) {
        UUID match = session.matchId().value();
        return beginCapture(session, request).then(inputs -> {
            if (previous != null && previous.reusable(match, request, inputs)) return ExactWork.once(() -> previous);
            return inputs.beginEnumeration().map(values -> PreparedInformationDomain.fromCompletedInputs(match, request, inputs, values));
        });
    }
}
