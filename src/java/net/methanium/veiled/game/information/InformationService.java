package net.methanium.veiled.game.information;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.player.GamePlayer;

public final class InformationService {
    private final GameSession session;
    public InformationService(GameSession session) {
        this.session = session;
    }

    public void resolve(ObservationRequest request, DeliveryTiming delivery) {
        resolve(request, delivery, null);
    }

    public void resolve(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId) {
        resolve(request, delivery, sourceAbilityId, InformationProvenance.empty());
    }

    public void resolve(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId,
            InformationProvenance provenance) {
        if (request.forceUnreliable() && provenance.unreliabilityCauses().isEmpty()) {
            provenance = new InformationProvenance(provenance.registrations(),
                java.util.Set.of(InformationUnreliabilityCause.FORCED));
        }
        GamePlayer observer = session.player(request.observer());
        if (!canReceive(observer, request.recipientPolicy())) return;

        InformationValue truth = request.mechanicalValue();

        Observation observation = new Observation(
            request.type(), request.observer(), request.target(), truth, truth,
            request.recipientPolicy(), session.round(), session.phase(), sourceAbilityId, request.forceUnreliable(), provenance);
        if (request.modificationPolicy() == InformationModificationPolicy.MODIFIABLE
                && request.forceUnreliable()) {
            InformationValue delivered = resolveUnreliableValue(request, truth);
            if (delivered == null) throw new IllegalStateException("Information domain returned null for " + request.type());
            if (delivered.type() != truth.type()) {
                throw new IllegalStateException("Information domain changed type from " + truth.type() + " to " + delivered.type());
            }
            observation = observation.withDeliveredValue(delivered);
        }
        session.audit("observation", "observer=" + request.observer()
            + ",mechanical=" + truth
            + ",delivered=" + observation.deliveredValue()
            + ",unreliable=" + request.forceUnreliable()
            + ",delivery=" + delivery);

        if (delivery == DeliveryTiming.IMMEDIATE) {
            deliverStored(observation, "immediate_information");
        } else {
            session.queueMorningObservation(observation);
        }
    }

    private InformationValue resolveUnreliableValue(ObservationRequest request, InformationValue truth) {
        return request.domain().sampleUnreliable(session, request);
    }

    public void deliverStored(Observation observation, String source) {
        GamePlayer recipient = session.player(observation.observer());
        if (canReceive(recipient, observation.recipientPolicy())) {
            recipient.knowledge().add(new KnowledgeEntry(
                observation.type(), observation.target(), observation.deliveredValue(), source,
                observation.sourceRound(), observation.sourcePhase()));
            session.ledger().observation(session.factContext(), observation);
            if (session.journal() != null) session.journal().informationDelivered(observation);
        }
    }

    public boolean canReceive(GamePlayer player, InformationRecipientPolicy policy) {
        return switch (policy) {
            case ALIVE_ONLY -> player.alive();
            case DEAD_ONLY -> !player.alive();
            case ALIVE_OR_DEAD -> true;
        };
    }
}
