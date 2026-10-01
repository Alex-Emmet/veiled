package net.methanium.veiled.game.information;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.player.GamePlayer;

public final class InformationService {
    private final GameSession session;
    private record PublicWorldKey(net.methanium.veiled.game.role.RosterConfiguration configuration,
            java.util.List<java.util.Set<String>> candidates) {}
    private final java.util.Map<PublicWorldKey, Boolean> publicWorlds = new java.util.HashMap<>();
    public InformationService(GameSession session) {
        this.session = session;
    }

    boolean publicWorldPossible(net.methanium.veiled.game.role.RosterConfiguration configuration,
            java.util.List<java.util.Set<String>> candidates) {
        var key = new PublicWorldKey(configuration, candidates);
        return publicWorlds.computeIfAbsent(key, ignored -> new net.methanium.veiled.game.role.RosterPlanner(session.content())
            .findMatching(configuration, candidates.stream().<java.util.function.Predicate<net.methanium.veiled.game.role.RoleDefinition>>
                map(roles -> role -> roles.contains(role.id())).toList()).isPresent());
    }

    public void resolve(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId) {
        resolve(request, delivery, sourceAbilityId, InformationProvenance.empty());
    }

    public void resolve(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId,
            InformationProvenance provenance) {
        if (sourceAbilityId == null || sourceAbilityId.isBlank()) throw new IllegalArgumentException("Observation requires a source ability");
        if (request.forceUnreliable() && provenance.unreliabilityCauses().isEmpty()) {
            provenance = new InformationProvenance(provenance.registrations(),
                java.util.Set.of(InformationUnreliabilityCause.FORCED));
        }
        GamePlayer observer = session.player(request.observer());
        if (!canReceive(observer, request.recipientPolicy())) return;

        InformationValue truth = request.mechanicalValue();

        Observation observation = new Observation(
            request.type(), request.observer(), request.subject(), truth, truth,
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
            deliverStored(observation);
        } else {
            session.queueMorningObservation(observation);
        }
    }

    private InformationValue resolveUnreliableValue(ObservationRequest request, InformationValue truth) {
        return request.domain().sampleUnreliable(session, request);
    }

    public void deliverStored(Observation observation) {
        GamePlayer recipient = session.player(observation.observer());
        if (canReceive(recipient, observation.recipientPolicy())) {
            String source = observation.sourceAbilityId();
            if (source == null || source.isBlank()) throw new IllegalStateException("Delivered observation has no source ability");
            recipient.knowledge().add(new KnowledgeEntry(
                observation.type(), observation.subject(), observation.deliveredValue(), source,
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
