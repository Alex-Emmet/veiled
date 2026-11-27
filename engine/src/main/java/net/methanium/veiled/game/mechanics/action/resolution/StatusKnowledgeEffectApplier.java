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

    void applyPoisonImmunity(AbilityResolution result) {
        var provenance = statusProvenance(result);
        for (StatusApplication status : result.effects().statusApplications()) {
            if (status.status().flags().contains(StatusFlag.POISON_IMMUNE))
                session.statuses().apply(status, provenance, result.effects()::applied);
        }
    }

    void applyStatuses(AbilityResolution result) {
        var provenance = statusProvenance(result);
        for (StatusApplication status : result.effects().statusApplications()) {
            if (!status.status().flags().contains(StatusFlag.POISON_IMMUNE)
                    && !session.statuses().apply(status, provenance, result.effects()::applied)) continue;
            result.effects().statusApplied(status);
            if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                session.ledger().statusApplication(session.factContext(), new NightStatusApplicationRecord(
                    session.round(), session.currentTick(), provenance.actor(),
                    provenance.abilityInstanceId(), provenance.abilityId(),
                    status.target(), status.status().id()));
            }
        }
    }

    private static EffectProvenance statusProvenance(AbilityResolution result) {
        return new EffectProvenance(result.intent().actorId(),
            result.ability().instanceId(), result.ability().definition().id());
    }

    void applyKnowledge(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (KnowledgeGrant grant : result.effects().knowledgeGrants()) {
                session.player(grant.recipient()).knowledge().add(grant.entry());
                result.effects().applied();
                session.ledger().knowledgeGrant(session.factContext(), new net.methanium.veiled.game.history.information.KnowledgeGrantRecord(
                    grant.recipient(), result.ability().definition().id(), grant.entry()));
            }
        }
    }

    ExactWork<?> beginObservations(List<AbilityResolution> results, java.util.function.Consumer<AbilityResolution> completed) {
        return ExactWork.sequence(results, result -> ExactWork.sequence(result.effects().observationsForDelivery(),
            request -> beginDelivery(result, request)).map(observations -> {
                completed.accept(result);
                return observations;
            }));
    }

    private ExactWork<InformationGeneration> beginDelivery(AbilityResolution result, ObservationRequest request) {
        var effects = result.effects();
        var provenance = new InformationProvenance(effects.registrationTrace(), effects.unreliabilityCauses());
        var effective = effects.unreliableInformationForced() ? request.forcedUnreliable() : request;

        return new ExactWork<>() {
            private ExactWork<InformationGeneration> pending;

            public boolean advance(ResolutionWorkBudget budget) {
                if (pending == null && !budget.trySpend()) return false;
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
