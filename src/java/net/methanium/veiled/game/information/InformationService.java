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
        GamePlayer observer = session.player(request.observer());
        if (!canReceive(observer, request.recipientPolicy())) return;

        InformationValue truth = request.trueValue();

        Observation observation = new Observation(
            request.type(), request.observer(), request.target(), truth, truth,
            request.recipientPolicy(), session.round(), session.phase(), sourceAbilityId, request.forceUnreliable());
        if (request.modificationPolicy() == InformationModificationPolicy.MODIFIABLE
                && request.forceUnreliable()) {
            InformationValue delivered = request.domain().sample(session, request);
            if (delivered == null) throw new IllegalStateException("Information domain returned null for " + request.type());
            if (delivered.type() != truth.type()) {
                throw new IllegalStateException("Information domain changed type from " + truth.type() + " to " + delivered.type());
            }
            observation = observation.withDeliveredValue(delivered);
        }
        session.audit("observation", "observer=" + request.observer()
            + ",truth=" + truth
            + ",delivered=" + observation.deliveredValue()
            + ",unreliable=" + request.forceUnreliable()
            + ",delivery=" + delivery);

        if (delivery == DeliveryTiming.IMMEDIATE) {
            deliverStored(observation, "immediate_information");
        } else {
            session.queueMorningObservation(observation);
        }
    }

    public void deliverStored(Observation observation, String source) {
        GamePlayer recipient = session.player(observation.observer());
        if (canReceive(recipient, observation.recipientPolicy())) {
            recipient.knowledge().add(new KnowledgeEntry(
                observation.type(), observation.target(), observation.deliveredValue(), source,
                observation.sourceRound(), observation.sourcePhase()));
            session.ledger().observation(observation);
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
