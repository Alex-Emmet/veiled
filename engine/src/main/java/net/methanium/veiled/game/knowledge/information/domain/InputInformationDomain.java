package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.session.state.GameSession;

public abstract class InputInformationDomain implements InformationDomain {
    protected abstract DomainInputs capture(
        GameSession session, ObservationRequest request);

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
        DomainInputs inputs = Objects.requireNonNull(capture(session, request));
        UUID match = session.matchId().value();
        if (previous != null && previous.reusable(match, request, inputs)) {
            return previous;
        }
        return PreparedInformationDomain.fromInputs(match, request, inputs);
    }
}
