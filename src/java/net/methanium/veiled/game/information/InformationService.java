package net.methanium.veiled.game.information;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.player.GamePlayer;

public final class InformationService {
    private final GameSession session;
    private final net.methanium.veiled.game.role.RosterPlanner planner;
    private record PublicWorldKey(net.methanium.veiled.game.role.RosterConfiguration configuration,
            java.util.List<java.util.Set<String>> candidates) {}
    private final java.util.Map<PublicWorldKey, Boolean> publicWorlds = new java.util.HashMap<>();
    private final java.util.Set<java.util.UUID> deliveredCommitments = new java.util.HashSet<>();
    private final java.util.Map<Observation, Integer> generatedRounds = new java.util.IdentityHashMap<>();
    public InformationService(GameSession session) {
        this.session = session;
        this.planner = new net.methanium.veiled.game.role.RosterPlanner(session.content());
    }

    boolean publicWorldPossible(net.methanium.veiled.game.role.RosterConfiguration configuration,
            java.util.List<java.util.Set<String>> candidates) {
        var key = new PublicWorldKey(configuration, candidates);
        return publicWorlds.computeIfAbsent(key, ignored -> planner
            .findMatching(configuration, candidates.stream().<java.util.function.Predicate<net.methanium.veiled.game.role.RoleDefinition>>
                map(roles -> role -> roles.contains(role.id())).toList()).isPresent());
    }

    public void resolve(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId) {
        resolve(request, delivery, sourceAbilityId, InformationProvenance.empty());
    }

    public void resolve(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId,
            InformationProvenance provenance) {
        resolve(request, delivery, sourceAbilityId, provenance, session.round());
    }

    public void resolve(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId,
            InformationProvenance provenance, int sourceRound) {
        if (sourceAbilityId == null || sourceAbilityId.isBlank()) throw new IllegalArgumentException("Observation requires a source ability");
        if (request.forceUnreliable() && provenance.unreliabilityCauses().isEmpty()) {
            provenance = new InformationProvenance(provenance.registrations(),
                java.util.Set.of(InformationUnreliabilityCause.FORCED));
        }
        GamePlayer observer = session.player(request.observer());
        if (!canReceive(observer, request.recipientPolicy())) return;

        InformationValue truth = request.mechanicalValue();
        var plausible = request.modificationPolicy() == InformationModificationPolicy.MODIFIABLE
            ? request.domain().validatedCandidates(session, request) : java.util.List.of(truth);
        InformationValue delivered = request.modificationPolicy() == InformationModificationPolicy.MODIFIABLE
                && request.forceUnreliable() ? session.random().choose(plausible) : truth;

        Observation observation = new Observation(
            request.type(), request.observer(), request.subject(), truth, delivered,
            request.recipientPolicy(), sourceRound, session.phase(), sourceAbilityId, request.forceUnreliable(), provenance, plausible);
        generatedRounds.put(observation, session.round());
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

    public void deliverStored(Observation observation) {
        deliverCopy(observation);
        Integer generated = generatedRounds.remove(observation);
        if (canReceive(session.player(observation.observer()), observation.recipientPolicy()))
            session.selectedRoles().copyObservation(observation, generated == null ? observation.sourceRound() : generated);
    }

    public void deliverCopy(Observation observation) {
        GamePlayer recipient = session.player(observation.observer());
        if (canReceive(recipient, observation.recipientPolicy())) {
            String source = observation.sourceAbilityId();
            if (source == null || source.isBlank()) throw new IllegalStateException("Delivered observation has no source ability");
            recipient.knowledge().add(new KnowledgeEntry(
                observation.type(), observation.subject(), observation.deliveredValue(), source,
                observation.sourceRound(), observation.sourcePhase(), observation.plausibleValues()));
            session.ledger().observation(session.factContext(), observation);
            if (session.journal() != null) session.journal().informationDelivered(observation);
        }
    }

    public void deliverStoredOnce(java.util.UUID commitmentId, Observation observation) {
        if (deliveredCommitments.contains(commitmentId)) return;
        Integer generated = generatedRounds.remove(observation);
        GamePlayer recipient = session.player(observation.observer());
        if (canReceive(recipient, observation.recipientPolicy())) {
            String source = observation.sourceAbilityId();
            if (source == null || source.isBlank()) throw new IllegalStateException("Delivered observation has no source ability");
            recipient.knowledge().addOnce(commitmentId, new KnowledgeEntry(
                observation.type(), observation.subject(), observation.deliveredValue(), source,
                observation.sourceRound(), observation.sourcePhase(), observation.plausibleValues()));
            session.ledger().observationOnce(commitmentId, session.factContext(), observation);
            if (session.journal() != null) session.journal().informationDeliveredOnce(commitmentId, observation);
            session.selectedRoles().copyObservation(observation, generated == null ? observation.sourceRound() : generated);
        }
        deliveredCommitments.add(commitmentId);
    }

    public boolean canReceive(GamePlayer player, InformationRecipientPolicy policy) {
        return switch (policy) {
            case ALIVE_ONLY -> player.alive();
            case DEAD_ONLY -> !player.alive();
            case ALIVE_OR_DEAD -> true;
        };
    }
}
