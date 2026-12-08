package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.PlayerNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.UUID;
import java.util.HashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.event.GameEvent;

import net.methanium.veiled.game.mechanics.resolution.ExactWork;


public final class EffectResolver {
    private final GameSession session;
    private final StatusKnowledgeEffectApplier statusKnowledge;
    private final RoleStateEffectApplier roleState;
    private final TerminalInformationApplier terminalInformation;
    private final LethalEffectResolver lethal;

    public EffectResolver(GameSession session) {
        this.session = session;
        this.statusKnowledge = new StatusKnowledgeEffectApplier(session);
        this.roleState = new RoleStateEffectApplier(session);
        this.terminalInformation = new TerminalInformationApplier(session, statusKnowledge);
        this.lethal = new LethalEffectResolver(session);
    }

    private void publishPrivateNotices(AbilityResolution result) {
        for (PlayerNoticeEffect notice : result.effects().notices()) {
            session.presentation().splash(notice.recipient(), "splash.veiled.ability_feedback.title", notice.translationKey());
            session.audit("private_ability_feedback", notice.toString());
        }
    }

    public EffectApplicationResult apply(List<AbilityResolution> results, DeathCause lethalCause) {
        return beginApplication(results, lethalCause).finishBlocking();
    }

    public ExactWork<EffectApplicationResult> beginApplication(List<AbilityResolution> results, DeathCause lethalCause) {
        if (results.stream().anyMatch(result -> result.effects().evaluationMode() != EvaluationMode.GAMEPLAY))
            throw new IllegalArgumentException("Terminal evaluation requires terminal application");
        var executions = session.actionExecutions();
        var context = session.factContext();
        for (var result : results) executions.applying(result, context);
        return ExactWork.sequence(results, result -> ExactWork.completed(result.successful() ? result : null))
            .then(successful -> beginMechanicalEffects(results, successful, lethalCause)
                .then(events -> statusKnowledge.beginObservations(successful, executions::completed)
                    .then(ignored -> beginCompletion(results, successful, events))));
    }

    public ExactWork<EffectApplicationResult> beginTerminalInformation(List<AbilityResolution> results) {
        return terminalInformation.begin(results);
    }

    private ExactWork<List<GameEvent>> beginMechanicalEffects(List<AbilityResolution> all,
            List<AbilityResolution> successful, DeathCause lethalCause) {
        List<GameEvent> events = new ArrayList<>();
        Map<UUID, LethalAttempt.SourceRole> sourceRoles = new HashMap<>();
        var failedNotices = ExactWork.forEach(all, result -> {
            if (result.successful()) return;
            publishPrivateNotices(result);
            session.views().publish(result.intent().actorId());
            session.actionExecutions().completed(result);
        });
        if (successful.isEmpty()) return failedNotices
            .then(ignored -> lethal.beginLethalBatch(successful, lethalCause, sourceRoles, events))
            .map(ignored -> events);

        var captureSources = ExactWork.forEach(successful, result -> {
            for (var attempt : result.effects().lethalAttempts()) {
                sourceRoles.computeIfAbsent(attempt.source(), source -> {
                    var player = session.player(source);
                    var role = player.role().definition();
                    return new LethalAttempt.SourceRole(role.id(), player.effectiveTeam(), role.archetype());
                });
            }
        });
        var commit = List.<Consumer<List<AbilityResolution>>>of(
            statusKnowledge::removeStatuses,
            one -> statusKnowledge.applyPoisonImmunity(one.getFirst()),
            one -> statusKnowledge.applyStatuses(one.getFirst()),
            one -> applyCommitmentEmissions(one.getFirst()),
            this::applyNominationPlacementEffects,
            this::applyCommittedEffects,
            one -> roleState.applyTransforms(one, events),
            roleState::applyTeamChanges,
            one -> roleState.applyRevivals(one, events),
            roleState::applyRoleMemory,
            roleState::applyMatchMemory,
            statusKnowledge::applyKnowledge,
            one -> lethal.applyExecutions(one, events));
        return failedNotices.then(ignored -> captureSources)
            .then(ignored -> commitPhases(successful, commit))
            .then(ignored -> lethal.beginLethalBatch(successful, lethalCause, sourceRoles, events))
            .map(ignored -> events);
    }

    private ExactWork<Void> commitPhases(List<AbilityResolution> results, List<Consumer<List<AbilityResolution>>> phases) {
        return ExactWork.stepped(new BooleanSupplier() {
            private int phase;
            private int index;

            @Override
            public boolean getAsBoolean() {
                var result = results.get(index);
                try (var capture = session.ledger().captureFacts(result.effects()::committedFact)) {
                    phases.get(phase).accept(List.of(result));
                }
                if (++index == results.size()) {
                    index = 0;
                    phase++;
                }
                return phase == phases.size();
            }
        }, () -> null, "Mechanical effect application is incomplete");
    }

    private ExactWork<EffectApplicationResult> beginCompletion(List<AbilityResolution> all,
            List<AbilityResolution> successful, List<GameEvent> events) {
        if (all.isEmpty()) return ExactWork.completed(new EffectApplicationResult(events));

        return ExactWork.forEach(successful, result -> addAbilityResolvedEvents(events, List.of(result)))
            .then(ignored -> beginPublishEffects(successful))
            .then(ignored -> ExactWork.forEach(all, result ->
                session.actionExecutions().recordCompleted(session.factContext(), result.executionId())))
            .map(ignored -> new EffectApplicationResult(events));
    }

    private void applyCommitmentEmissions(AbilityResolution result) {
        for (var emission : result.effects().commitmentEmissions()) {
            net.methanium.veiled.game.history.HistoryFact fact = switch (emission) {
                case CommitmentEmission.Fact value -> value.value();
                case CommitmentEmission.Borrow value -> new net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.Borrow(
                    value.effect().owner(), value.effect().copiedRoleId(), value.effect().abilityId(), value.effect().selectedRound());
                case CommitmentEmission.Veto value -> new net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.BoardVeto(
                    value.effect().councillor(), value.effect().target(), value.effect().nominationId(),
                    value.effect().sourceIdentity(), value.effect().targetIdentity());
            };
            session.ledger().causalFact(session.factContext(), fact);
            if (emission instanceof CommitmentEmission.Borrow) session.selectedRoles().applyBorrow(
                (net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.Borrow) fact);
            if (emission instanceof CommitmentEmission.Veto) session.selectedRoles().applyVeto(
                (net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.BoardVeto) fact);
            result.effects().applied();
        }
        if (result.effects().observations().isEmpty()) {
            for (var check : result.effects().registrationTrace()) {
                session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.information.RegistrationCheckRecord(
                    result.intent().actorId(), result.ability().instanceId(), result.ability().definition().id(), check.subject(), check));
            }
        }
        for (var suppression : result.effects().suppressions()) {
            session.suppressions().apply(suppression);
            result.effects().applied();
            session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.action.AbilitySuppressionRecord(
                session.round(), result.intent().actorId(), result.ability().definition().id(), suppression.target(),
                suppression.abilityInstanceIds(), suppression.expiry()));
        }
        publishPrivateNotices(result);
        for (PublicNoticeEffect notice : result.effects().publicNotices()) {
            result.effects().applied();
            session.recordPublicDeclaration(notice);
            session.presentation().noticeAll(new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.PUBLIC_DECLARATION, notice.titleTranslationKey(), notice.subtitleTranslationKey(), notice.argument(), "declaration"));
            session.audit("public_ability_feedback", result.ability().definition().id());
        }
    }

    private ExactWork<Void> beginPublishEffects(List<AbilityResolution> results) {
        return ExactWork.stepped(new BooleanSupplier() {
            private final LinkedHashSet<UUID> recipients = new LinkedHashSet<>();
            private int index;
            private boolean shared;

            @Override
            public boolean getAsBoolean() {
                if (!shared && index < results.size()) {
                    var result = results.get(index++);
                    shared = result.effects().hasSharedViewEffects();
                    if (!shared) {
                        recipients.add(result.intent().actorId());
                        result.effects().knowledgeGrants().forEach(grant -> recipients.add(grant.recipient()));
                        result.effects().observations().forEach(request -> recipients.add(request.observer()));
                    }
                    return false;
                }
                if (shared) session.views().publishAll();
                else session.views().publishAffected(recipients);
                return true;
            }
        }, () -> null, "Effect publication is incomplete");
    }

    private void addAbilityResolvedEvents(List<GameEvent> events, List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            if (!result.successful()) continue;
            if (result.ability().nature() == net.methanium.veiled.game.mechanics.ability.definition.AbilityNature.APPARENT) continue;
            var targets = new LinkedHashSet<UUID>(result.intent().target().explicitPlayers());
            targets.addAll(result.effects().explicitTargets());
            events.add(new GameEvent.AbilityResolved(result.intent().actorId(),
                result.ability().instanceId(), result.ability().definition().id(), List.copyOf(targets)));
        }
    }

    private void applyCommittedEffects(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            if (!result.successful()) continue;
            var source = net.methanium.veiled.game.mechanics.effect.CommittedEffectSource.from(session, result);
            if (!result.effects().executionWins().isEmpty()
                    || !result.effects().executionRegistrationWins().isEmpty() || !result.effects().executionPardons().isEmpty())
                result.effects().applied();
            for (var effect : result.effects().scheduledLethals()) {
                if (effect.prerequisite() != null && !result.effects().wasStatusApplied(effect.prerequisite())) continue;
                session.committedEffects().schedule(new net.methanium.veiled.game.mechanics.effect.ScheduledLethalEffect(source, effect.target(),
                    effect.resolveRound(), effect.resolveStep(), effect.attackKind(), effect.policy()));
                result.effects().applied();
            }
            for (var effect : result.effects().executionWins()) session.committedEffects().addWinEffect(
                new net.methanium.veiled.game.mechanics.effect.ExecutionWinEffect(source, effect.executionTarget(),
                    effect.nominationId(), effect.expiresAfterRound(), effect.winningTeam(), effect.priority(),
                    effect.ruleId(), effect.descriptionTranslationKey(), effect.ownerLife()));
            for (var effect : result.effects().executionRegistrationWins()) session.committedEffects().addExecutionRegistrationWin(
                new net.methanium.veiled.game.mechanics.effect.ExecutionRegistrationWinEffect(source, effect.registeredRoleId(),
                    effect.winningTeam(), effect.priority(), effect.ruleId(), effect.descriptionTranslationKey(),
                    effect.expiry(), effect.expiry() == net.methanium.veiled.game.mechanics.effect.CommittedEffectExpiry.END_OF_ROUND
                        ? session.round() : Integer.MAX_VALUE, effect.ownerLife()));
            for (var effect : result.effects().executionPardons()) session.committedEffects().addPardon(
                new net.methanium.veiled.game.mechanics.effect.ExecutionPardonEffect(source, effect.target(), effect.expiresAfterRound()));
        }
    }

    private void applyNominationPlacementEffects(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (NominationPlacementEffect effect : result.effects().nominationPlacementEffects()) {
                session.meeting().applyPlacementEffect(effect);
                result.effects().applied();
            }
        }
    }
}
