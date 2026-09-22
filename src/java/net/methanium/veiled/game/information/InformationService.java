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
        GamePlayer observer = session.player(request.observer());
        if (!canReceive(observer, request.recipientPolicy())) return;

        InformationValue truth = request.trueValue();

        Observation observation = new Observation(
            request.type(), request.observer(), request.target(), truth, truth,
            request.recipientPolicy());
        if (request.modificationPolicy() == InformationModificationPolicy.MODIFIABLE
                && request.forceUnreliable()) {
            observation = observation.withDeliveredValue(request.domain().sample(session, request));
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
                observation.type(), observation.target(), observation.deliveredValue(), source, session.round()));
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
