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
        return beginCapture(session, request).finishBlocking();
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

    public static InputInformationDomain copiedPacket(InformationCandidateSet candidates,
            net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue template) {
        var inputs = new CopiedPacketInputs(candidates, template);
        return resumable((session, request) -> ExactWork.completed(inputs));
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
        return beginPreparation(session, request, previous).finishBlocking();
    }

    @Override
    public final ExactWork<PreparedInformationDomain> beginPreparation(GameSession session,
            ObservationRequest request, PreparedInformationDomain previous) {
        UUID match = session.matchId().value();
        return beginCapture(session, request).then(inputs -> {
            if (previous != null && previous.reusable(match, request, inputs)) return ExactWork.completed(previous);
            if (inputs instanceof PlayerListInputs combinations) {
                return combinations.beginCandidateSet()
                    .map(candidates -> new PreparedInformationDomain(match, request, inputs, candidates));
            }
            if (inputs instanceof CopiedPacketInputs copy) {
                var packet = copy.beginCandidateSet();
                if (packet != null) {
                    if (!request.mechanicalValue().equals(InformationValue.receivedInformation(copy.template()))) {
                        throw new IllegalStateException("Copied information domain excludes truth");
                    }
                    return packet.map(candidates -> new PreparedInformationDomain(match, request, inputs, candidates));
                }
            }
            var store = session.host().informationCandidateStore();
            if (store != null && !(inputs instanceof LiteralInputs)) {
                return PreparedCandidatePages.beginPreparation(store, request.mechanicalValue(), visitor -> inputs.beginVisit(store, visitor))
                    .map(candidates -> new PreparedInformationDomain(match, request, inputs, candidates));
            }
            return inputs.beginEnumeration().then(values -> PreparedInformationDomain.beginValidation(match, request, inputs, values));
        });
    }
}
