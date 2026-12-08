package net.methanium.veiled.game.mechanics.action.resolution;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.history.action.TerminalInformationProjectionRecord;
import net.methanium.veiled.game.history.action.TerminalInformationProjectionRecord.OmittedOutput;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.session.state.GameSession;

final class TerminalInformationApplier {
    private final GameSession session;
    private final StatusKnowledgeEffectApplier observations;

    TerminalInformationApplier(GameSession session, StatusKnowledgeEffectApplier observations) {
        this.session = session;
        this.observations = observations;
    }

    ExactWork<EffectApplicationResult> begin(List<AbilityResolution> results) {
        if (session.outcome() == null) throw new IllegalStateException("Terminal information requires a fixed outcome");
        if (results.stream().anyMatch(result -> result.effects().evaluationMode() != EvaluationMode.TERMINAL_INFORMATION))
            throw new IllegalArgumentException("Terminal information requires terminal evaluation");

        Set<UUID> recipients = new LinkedHashSet<>();
        return ExactWork.sequence(results, this::beginPreparation)
            .then(accepted -> observations.beginObservations(accepted, ignored -> {})
                .then(ignored -> ExactWork.forEach(accepted, result -> complete(result, recipients))))
            .map(ignored -> {
                if (!recipients.isEmpty()) session.views().publishAffected(recipients);
                return new EffectApplicationResult(List.of());
            });
    }

    private ExactWork<AbilityResolution> beginPreparation(AbilityResolution result) {
        var effects = result.effects();
        var emissions = effects.commitmentEmissions();
        var executions = session.actionExecutions();
        var context = session.factContext();
        boolean accepted = result.successful() && (!effects.observationsForDelivery().isEmpty()
            || emissions.stream().anyMatch(CommitmentEmission.Evidence.class::isInstance));
        if (accepted) executions.applying(result, context);
        else executions.evaluated(result, context);

        var omissions = effects.terminalOmissions();
        return ExactWork.forEach(emissions, emission -> {
            switch (emission) {
                case CommitmentEmission.Evidence evidence -> {
                    if (accepted) {
                        try (var capture = session.ledger().captureFacts(effects::committedFact)) {
                            session.ledger().causalFact(session.factContext(), evidence.value());
                            effects.applied();
                        }
                    }
                }
                case CommitmentEmission.Unclassified ignored -> omissions.add(OmittedOutput.UNCLASSIFIED_FACTS);
                case CommitmentEmission.Rule ignored -> omissions.add(OmittedOutput.RULE_COMMITMENTS);
                case CommitmentEmission.Borrow ignored -> omissions.add(OmittedOutput.RULE_COMMITMENTS);
                case CommitmentEmission.Veto ignored -> omissions.add(OmittedOutput.RULE_COMMITMENTS);
            }
        }).then(ignored -> ExactWork.once(() -> {
            var completionContext = session.factContext();
            if (!omissions.isEmpty()) {
                try (var capture = session.ledger().captureFacts(effects::committedFact)) {
                    session.ledger().causalFact(completionContext,
                        new TerminalInformationProjectionRecord(result.executionId(), omissions));
                }
            }
            if (accepted) return result;
            executions.recordExcluded(completionContext, result);
            return null;
        }));
    }

    private void complete(AbilityResolution result, Set<UUID> recipients) {
        result.effects().observationsForDelivery().forEach(request -> recipients.add(request.observer()));
        session.actionExecutions().completed(result);
        session.actionExecutions().recordCompleted(session.factContext(), result.executionId());
    }
}
