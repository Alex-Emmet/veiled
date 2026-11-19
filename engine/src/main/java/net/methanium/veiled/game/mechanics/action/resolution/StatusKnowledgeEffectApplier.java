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

    void deliverObservations(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            var provenance = new net.methanium.veiled.game.knowledge.information.delivery.InformationProvenance(
                result.effects().registrationTrace(), result.effects().unreliabilityCauses());
            for (ObservationRequest request : result.effects().observations()) {
                ObservationRequest effective = result.effects().unreliableInformationForced()
                    ? request.forcedUnreliable() : request;
                var generation = session.information().resolve(effective, result.ability().definition().deliveryTiming(),
                    result.ability().definition().id(), provenance, result.selectedRound() == null ? session.round() : result.selectedRound(),
                    result.executionId());
                if (generation == net.methanium.veiled.game.knowledge.information.delivery.InformationGeneration.GENERATED)
                    result.effects().applied();
            }
        }
    }
}
