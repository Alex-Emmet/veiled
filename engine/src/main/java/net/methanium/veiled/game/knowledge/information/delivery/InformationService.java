package net.methanium.veiled.game.knowledge.information.delivery;

import net.methanium.veiled.game.knowledge.information.domain.InformationCandidateSet;
import net.methanium.veiled.game.knowledge.information.domain.PreparedInformationDomain;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.session.random.GameRandom;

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
        return beginResolve(request, delivery, sourceAbilityId, provenance, sourceRound, executionId).finishBlocking();
    }

    public ExactWork<InformationGeneration> beginResolve(
            ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId, InformationProvenance provenance,
            int sourceRound, net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        if (sourceAbilityId == null || sourceAbilityId.isBlank()) throw new IllegalArgumentException("Observation requires a source ability");
        var rejected = checkRecipient(request, executionId);
        if (rejected != null) return ExactWork.completed(rejected);

        var source = request.forceUnreliable() && provenance.unreliabilityCauses().isEmpty()
            ? new InformationProvenance(provenance.registrations(), java.util.Set.of(InformationUnreliabilityCause.FORCED))
            : provenance;
        var commitment = new Commitment(request, delivery, sourceAbilityId, source, sourceRound, executionId);
        if (request.modificationPolicy() != InformationModificationPolicy.MODIFIABLE) {
            return ExactWork.once(() -> {
                var currentRejection = checkRecipient(request, executionId);
                return currentRejection != null ? currentRejection : generate(commitment,
                    new InformationCandidateSet(java.util.List.of(request.mechanicalValue())), request.mechanicalValue());
            });
        }
        return request.domain().beginPreparation(session, request, request.preparedDomain())
            .then(prepared -> beginSelection(commitment, prepared));
    }

    private record Commitment(ObservationRequest request, DeliveryTiming delivery, String sourceAbilityId,
            InformationProvenance provenance, int sourceRound,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId) {}

    private InformationGeneration checkRecipient(ObservationRequest request,
            net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        if (!valid(request.validity())) {
            cancel(executionId, 0, request.observer());
            return InformationGeneration.INVALIDATED;
        }
        return canReceive(session.player(request.observer()), request.recipientPolicy()) ? null : InformationGeneration.RECIPIENT_INELIGIBLE;
    }

    private ExactWork<InformationGeneration> beginSelection(Commitment commitment, PreparedInformationDomain initial) {
        var request = commitment.request();
        var executionId = commitment.executionId();
        return new ExactWork<>() {
            private PreparedInformationDomain prepared = initial;
            private GameRandom.IndexReservation reservation;
            private InformationCandidateSet.Lease lease;
            private ExactWork<InformationValue> read;
            private ExactWork<PreparedInformationDomain> recapture;
            private InformationValue selected;
            private InformationGeneration result;
            private boolean cancelled;

            @Override
            public boolean advance(ResolutionWorkBudget budget) {
                if (result != null) return true;
                if (cancelled) throw new IllegalStateException("Cancelled observation selection");
                return ExactWork.advanceOrCancel(() -> advanceSelection(budget), this::cancel);
            }

            private boolean advanceSelection(ResolutionWorkBudget budget) {
                while (true) {
                    if (read == null) {
                        if (!budget.trySpend()) return false;
                        result = checkRecipient(request, executionId);
                        if (result != null) return true;
                        if (!request.forceUnreliable()) {
                            result = generate(commitment, prepared.candidates(), request.mechanicalValue());
                            return true;
                        }

                        lease = prepared.candidates().retain();
                        reservation = session.random().reserveIndex(prepared.candidates().candidateCount());
                        read = lease.beginReadOrdinal(reservation.index());
                        if (!prepared.candidates().requiresResumableRead()) return commit(read.finishBlocking());
                    }
                    if (selected == null) {
                        if (!read.advance(budget)) return false;
                        selected = read.completedValue();
                        recapture = request.domain().beginPreparation(session, request, prepared);
                    }
                    result = checkRecipient(request, executionId);
                    if (result != null) {
                        cancel();
                        return true;
                    }
                    if (!recapture.advance(budget)) return false;
                    var current = recapture.completedValue();
                    if (current == prepared) return commit(selected);

                    release();
                    prepared = current;
                }
            }

            private boolean commit(InformationValue value) {
                result = checkRecipient(request, executionId);
                if (result == null) {
                    reservation.commit();
                    result = generate(commitment, prepared.candidates(), value);
                }
                release();
                return true;
            }

            private void release() {
                if (reservation != null) reservation.close();
                if (lease != null) lease.close();
                reservation = null;
                lease = null;
                read = null;
                recapture = null;
                selected = null;
            }

            @Override
            public InformationGeneration completedValue() {
                if (result == null) throw new IllegalStateException("Observation selection is incomplete");
                return result;
            }

            @Override
            public void cancel() {
                cancelled = true;
                if (read != null) read.cancel();
                if (recapture != null) recapture.cancel();
                release();
            }
        };
    }

    private InformationGeneration generate(Commitment commitment, InformationCandidateSet plausible, InformationValue delivered) {
        var request = commitment.request();
        var truth = request.mechanicalValue();
        var delivery = commitment.delivery();
        var executionId = commitment.executionId();

        Observation observation = new Observation(
            request.type(), request.observer(), request.subject(), truth, delivered,
            request.recipientPolicy(), commitment.sourceRound(), session.phase(), commitment.sourceAbilityId(),
            request.forceUnreliable(), commitment.provenance(), plausible,
            executionId, 0, request.validity());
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
            observation.sourceRound(), observation.sourcePhase(), observation.candidates());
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
