package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.knowledge.information.delivery.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusRemoval;

import java.util.List;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

final class StatusKnowledgeEffectApplier {
    private final GameSession session;

    StatusKnowledgeEffectApplier(GameSession session) {
        this.session = session;
    }

    void removeStatuses(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (StatusRemoval removal : result.effects().statusRemovals()) {
                int before = session.player(removal.target()).statuses().size();
                if (removal.appliedRound() == null) {
                    session.statuses().remove(session.player(removal.target()), removal.status(), removal.source());
                } else {
                    session.statuses().remove(session.player(removal.target()), removal.status(), removal.source(), removal.appliedRound());
                }
                if (session.player(removal.target()).statuses().size() != before) result.effects().applied();
            }
        }
    }

    void applyStatuses(List<AbilityResolution> results) {
        // Protection must apply before poison, including effects from the same night step.
        for (AbilityResolution result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
            var provenance = new EffectProvenance(result.intent().actorId(),
                result.ability().instanceId(), result.ability().definition().id());
            for (StatusApplication status : result.effects().statusApplications()) {
                if (status.status().flags().contains(StatusFlag.POISON_IMMUNE)) session.statuses().apply(status, provenance);
            }
            }
        }
        for (AbilityResolution result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
            EffectProvenance provenance = new EffectProvenance(result.intent().actorId(),
                result.ability().instanceId(), result.ability().definition().id());
            for (StatusApplication status : result.effects().statusApplications()) {
                if (!status.status().flags().contains(StatusFlag.POISON_IMMUNE)
                        && !session.statuses().apply(status, provenance)) continue;
                result.effects().statusApplied(status);
                if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                    session.ledger().statusApplication(session.factContext(), new NightStatusApplicationRecord(
                        session.round(), session.currentTick(), result.intent().actorId(),
                        result.ability().instanceId(), result.ability().definition().id(),
                        status.target(), status.status().id()));
                }
                result.effects().applied();
            }
            }
        }
    }

    void applyKnowledge(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (KnowledgeGrant grant : result.effects().knowledgeGrants()) {
                result.effects().applied();
                session.player(grant.recipient()).knowledge().add(grant.entry());
                session.ledger().knowledgeGrant(session.factContext(), new net.methanium.veiled.game.history.information.KnowledgeGrantRecord(
                    grant.recipient(), result.ability().definition().id(), grant.entry()));
            }
        }
    }

    private record Delivery(AbilityResolution result, ObservationRequest request) {}

    ExactWork<List<InformationGeneration>> beginObservations(List<AbilityResolution> results) {
        var deliveries = results.stream().flatMap(result -> result.effects().observations().stream()
            .map(request -> new Delivery(result, request))).toList();
        return ExactWork.sequence(deliveries, this::beginDelivery);
    }

    private ExactWork<InformationGeneration> beginDelivery(Delivery delivery) {
        var result = delivery.result();
        var effects = result.effects();
        var provenance = new InformationProvenance(effects.registrationTrace(), effects.unreliabilityCauses());
        var effective = effects.unreliableInformationForced() ? delivery.request().forcedUnreliable() : delivery.request();

        return new ExactWork<>() {
            private ExactWork<InformationGeneration> pending;

            public boolean advance(ResolutionWorkBudget budget) {
                try (var ignored = session.ledger().captureFacts(effects::committedFact)) {
                    if (pending == null) {
                        pending = session.information().beginResolve(effective, result.ability().definition().deliveryTiming(),
                            result.ability().definition().id(), provenance,
                            result.selectedRound() == null ? session.round() : result.selectedRound(), result.executionId())
                            .map(generation -> {
                                if (generation == InformationGeneration.GENERATED) effects.applied();
                                return generation;
                            });
                    }
                    return pending.advance(budget);
                }
            }

            public InformationGeneration completedValue() { return pending.completedValue(); }
            public void cancel() { if (pending != null) pending.cancel(); }
        };
    }
}
