package net.methanium.veiled.game.information;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.action.MisinformationRules;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.status.StatusFlag;
import net.methanium.veiled.game.information.registration.RegistrationIdentity;

public final class InformationService {
    private final GameSession session;
    public InformationService(GameSession session) {
        this.session = session;
    }

    public void resolve(ObservationRequest request, DeliveryTiming delivery) {
        GamePlayer observer = session.player(request.observer());
        if (!canReceive(observer, request.recipientPolicy())) return;

        InformationValue truth = request.trueValue() == null ? legacyTruth(request) : request.trueValue();

        Observation observation = new Observation(
            request.type(), request.observer(), request.target(), truth, truth,
            request.recipientPolicy());
        if (request.modificationPolicy() == InformationModificationPolicy.MODIFIABLE
                && (request.forceMisinformation() || !session.characterFunctions(observer))) {
            var rule = request.misinformationRule() == null
                ? MisinformationRules.forValue(truth) : request.misinformationRule();
            observation = observation.withDeliveredValue(rule.falseValue(session, request));
        }
        session.audit("observation", request.observer() + ":" + observation.deliveredValue()
            + ":" + delivery);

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
                observation.type(), observation.target(), observation.deliveredValue(), source));
        }
    }

    public boolean canReceive(GamePlayer player, InformationRecipientPolicy policy) {
        return switch (policy) {
            case ALIVE_ONLY -> player.alive();
            case DEAD_ONLY -> !player.alive();
            case ALIVE_OR_DEAD -> true;
        };
    }

    private InformationValue legacyTruth(ObservationRequest request) {
        RegistrationIdentity registration = request.target() == null ? null
            : session.registration().resolve(request.observer(), request.target());
        return switch (request.type()) {
            case PLAYER_ROLE -> InformationValue.role(registration.roleId());
            case PLAYER_ARCHETYPE -> InformationValue.archetype(registration.archetype().name());
            case PLAYER_TEAM -> InformationValue.team(registration.team().name());
            case ROLE_PRESENT -> InformationValue.yesNo(true);
            case ROLE_ABSENT -> InformationValue.yesNo(false);
            case BOOLEAN_RESULT -> InformationValue.yesNo(true);
            case COUNT_RESULT -> InformationValue.integer(0);
            case CUSTOM -> InformationValue.text("");
        };
    }
}
