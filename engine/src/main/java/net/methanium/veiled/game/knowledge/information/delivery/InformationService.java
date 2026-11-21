package net.methanium.veiled.game.knowledge.information.delivery;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;


import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class InformationService {
    private final GameSession session;
    private final net.methanium.veiled.game.content.role.roster.search.RosterPlanner planner;
    private record PublicWorldKey(net.methanium.veiled.game.content.role.roster.model.RosterConfiguration configuration,
            java.util.List<java.util.Set<String>> candidates) {}
    private final java.util.Map<PublicWorldKey, Boolean> publicWorlds = new java.util.HashMap<>();
    private final java.util.Set<java.util.UUID> deliveredCommitments = new java.util.HashSet<>();
    public InformationService(GameSession session) {
        this.session = session;
        this.planner = new net.methanium.veiled.game.content.role.roster.search.RosterPlanner(session.content());
    }

    public boolean publicWorldPossible(net.methanium.veiled.game.content.role.roster.model.RosterConfiguration configuration,
            java.util.List<java.util.Set<String>> candidates) {
        var key = new PublicWorldKey(configuration, candidates);
        return publicWorlds.computeIfAbsent(key, ignored -> planner
            .findMatching(configuration, candidates.stream().<java.util.function.Predicate<net.methanium.veiled.game.content.role.definition.RoleDefinition>>
                map(roles -> role -> roles.contains(role.id())).toList()).isPresent());
    }

    public InformationGeneration resolve(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId) {
        return resolve(request, delivery, sourceAbilityId, InformationProvenance.empty());
    }

    public InformationGeneration resolve(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId,
            InformationProvenance provenance) {
        return resolve(request, delivery, sourceAbilityId, provenance, session.round());
    }

    public InformationGeneration resolve(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId,
            InformationProvenance provenance, int sourceRound) {
        return resolve(request, delivery, sourceAbilityId, provenance, sourceRound, null);
    }

    public InformationGeneration resolve(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId,
            InformationProvenance provenance, int sourceRound,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        return beginResolve(request, delivery, sourceAbilityId, provenance, sourceRound, executionId).finish();
    }

    public net.methanium.veiled.game.mechanics.resolution.ExactWork<InformationGeneration> beginResolve(
            ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId, InformationProvenance provenance,
            int sourceRound, net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        if (sourceAbilityId == null || sourceAbilityId.isBlank()) throw new IllegalArgumentException("Observation requires a source ability");
        if (!valid(request.validity())) {
            cancel(executionId, 0, request.observer());
            return net.methanium.veiled.game.mechanics.resolution.ExactWork.completed(InformationGeneration.INVALIDATED);
        }
        var observer = session.player(request.observer());
        if (!canReceive(observer, request.recipientPolicy())) {
            return net.methanium.veiled.game.mechanics.resolution.ExactWork.completed(InformationGeneration.RECIPIENT_INELIGIBLE);
        }
        var source = request.forceUnreliable() && provenance.unreliabilityCauses().isEmpty()
            ? new InformationProvenance(provenance.registrations(), java.util.Set.of(InformationUnreliabilityCause.FORCED))
            : provenance;
        var plausible = request.modificationPolicy() == InformationModificationPolicy.MODIFIABLE
            ? request.domain().beginPreparation(session, request, request.preparedDomain())
                .map(net.methanium.veiled.game.knowledge.information.domain.PreparedInformationDomain::values)
            : net.methanium.veiled.game.mechanics.resolution.ExactWork.completed(java.util.List.of(request.mechanicalValue()));
        return plausible.map(values -> generate(request, delivery, sourceAbilityId, source, sourceRound, executionId, values));
    }

    private InformationGeneration generate(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId,
            InformationProvenance provenance, int sourceRound,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId, java.util.List<InformationValue> plausible) {
        if (!valid(request.validity())) {
            cancel(executionId, 0, request.observer());
            return InformationGeneration.INVALIDATED;
        }
        if (!canReceive(session.player(request.observer()), request.recipientPolicy())) return InformationGeneration.RECIPIENT_INELIGIBLE;
        var truth = request.mechanicalValue();
        InformationValue delivered = request.modificationPolicy() == InformationModificationPolicy.MODIFIABLE
                && request.forceUnreliable() ? session.random().choose(plausible) : truth;

        Observation observation = new Observation(
            request.type(), request.observer(), request.subject(), truth, delivered,
            request.recipientPolicy(), sourceRound, session.phase(), sourceAbilityId, request.forceUnreliable(), provenance, plausible);
        observation = observation.withValidity(request.validity()).withCorrelation(executionId, 0);
        long generationId = session.ledger().recordFact(session.factContext(),
            new net.methanium.veiled.game.history.information.ObservationGeneratedRecord(executionId, observation)).id();
        observation = observation.withCorrelation(executionId, generationId);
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
        return InformationGeneration.GENERATED;
    }

    public void deliverStored(Observation observation) {
        if (deliverCopy(observation)) session.selectedRoles().copyObservation(observation);
    }

    public boolean deliverCopy(Observation observation) {
        GamePlayer recipient = session.player(observation.observer());
        if (!valid(observation.validity())) {
            cancel(observation.executionId(), observation.generationFactId(), observation.observer());
            return false;
        }
        if (canReceive(recipient, observation.recipientPolicy())) {
            recipient.knowledge().add(knowledgeEntry(observation));
            session.ledger().observation(session.factContext(), observation);
            recordDelivery(observation);
            if (session.journal() != null) session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.InformationDelivered(null, observation)));
            return true;
        }
        return false;
    }

    public void deliverStoredOnce(java.util.UUID commitmentId, Observation observation) {
        if (deliveredCommitments.contains(commitmentId)) return;
        GamePlayer recipient = session.player(observation.observer());
        if (!valid(observation.validity())) {
            cancel(observation.executionId(), observation.generationFactId(), observation.observer());
            deliveredCommitments.add(commitmentId);
            return;
        }
        if (canReceive(recipient, observation.recipientPolicy())) {
            recipient.knowledge().addOnce(commitmentId, knowledgeEntry(observation));
            session.ledger().observationOnce(commitmentId, session.factContext(), observation);
            recordDelivery(observation);
            if (session.journal() != null) session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.InformationDelivered(commitmentId, observation)));
            session.selectedRoles().copyObservation(observation);
        }
        deliveredCommitments.add(commitmentId);
    }

    private static KnowledgeEntry knowledgeEntry(Observation observation) {
        String source = observation.sourceAbilityId();
        if (source == null || source.isBlank()) throw new IllegalStateException("Delivered observation has no source ability");
        return new KnowledgeEntry(observation.type(), observation.subject(), observation.deliveredValue(), source,
            observation.sourceRound(), observation.sourcePhase(), observation.plausibleValues());
    }

    private boolean valid(InformationValidity validity) {
        return switch (validity) {
            case InformationValidity.Always ignored -> true;
            case InformationValidity.SameLivingLife life -> life.boundary().sameLivingLife(
                session.player(life.boundary().playerId()));
        };
    }

    private void cancel(net.methanium.veiled.game.history.action.ActionExecutionId executionId, long generationFactId,
            java.util.UUID observer) {
        session.ledger().causalFact(session.factContext(),
            new net.methanium.veiled.game.history.information.ObservationCancellationRecord(executionId, generationFactId, observer));
    }

    private void recordDelivery(Observation observation) {
        session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.information.ObservationDeliveryRecord(
            observation.executionId(), observation.generationFactId(), observation, session.outcome() != null));
    }

    public boolean canReceive(GamePlayer player, InformationRecipientPolicy policy) {
        return switch (policy) {
            case ALIVE_ONLY -> player.alive();
            case DEAD_ONLY -> !player.alive();
            case ALIVE_OR_DEAD -> true;
        };
    }
}
