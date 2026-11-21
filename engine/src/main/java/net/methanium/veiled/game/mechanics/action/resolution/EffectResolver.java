package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.PlayerNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.UUID;
import java.util.stream.Collectors;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.event.GameEvent;

import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public final class EffectResolver {
    private final GameSession session;
    private final StatusKnowledgeEffectApplier statusKnowledge;
    private final RoleStateEffectApplier roleState;
    private final LethalEffectResolver lethal;

    public EffectResolver(GameSession session) {
        this.session = session;
        this.statusKnowledge = new StatusKnowledgeEffectApplier(session);
        this.roleState = new RoleStateEffectApplier(session);
        this.lethal = new LethalEffectResolver(session);
    }

    private void publishPrivateNotices(AbilityResolution result) {
        for (PlayerNoticeEffect notice : result.effects().notices()) {
            session.presentation().splash(notice.recipient(), "splash.veiled.ability_feedback.title", notice.translationKey());
            session.audit("private_ability_feedback", notice.toString());
        }
    }

    public EffectApplicationResult apply(List<AbilityResolution> results, DeathCause lethalCause) {
        return beginApplication(results, lethalCause).finish();
    }

    public ExactWork<EffectApplicationResult> beginApplication(List<AbilityResolution> results, DeathCause lethalCause) {
        var successful = results.stream().filter(AbilityResolution::successful).toList();
        return ExactWork.once(() -> {
            for (AbilityResolution result : results) {
                if (result.successful()) continue;
                publishPrivateNotices(result);
                session.views().publish(result.intent().actorId());
            }
            return applyMechanicalEffects(successful, lethalCause);
        }).then(events -> statusKnowledge.beginObservations(successful)
            .map(ignored -> completeApplication(results, successful, events)));
    }

    private EffectApplicationResult completeApplication(List<AbilityResolution> all, List<AbilityResolution> successful,
            List<GameEvent> events) {
        addAbilityResolvedEvents(events, successful);
        publishEffects(successful);
        for (var result : all) {
            var status = result.effects().invalidated() ? net.methanium.veiled.game.history.action.ActionResolutionStatus.INVALIDATED
                : result.effects().wasApplied() ? net.methanium.veiled.game.history.action.ActionResolutionStatus.APPLIED
                : net.methanium.veiled.game.history.action.ActionResolutionStatus.NO_EFFECT;
            session.ledger().actionResolution(session.factContext(), result.history(session, status, result.effects().committedFactIds()));
        }
        return new EffectApplicationResult(events);
    }

    private void captureEach(List<AbilityResolution> results, java.util.function.Consumer<List<AbilityResolution>> commit) {
        for (var result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
                commit.accept(List.of(result));
            }
        }
    }

    private List<GameEvent> applyMechanicalEffects(List<AbilityResolution> results, DeathCause lethalCause) {
        List<GameEvent> events = new ArrayList<>();
        Map<java.util.UUID, LethalAttempt.SourceRole> sourceRoles = results.stream()
            .flatMap(result -> result.effects().lethalAttempts().stream())
            .map(LethalAttempt::source).distinct()
            .collect(Collectors.toMap(source -> source, source -> {
                var role = session.player(source).role().definition();
                return new LethalAttempt.SourceRole(role.id(), session.player(source).effectiveTeam(), role.archetype());
            }));
        captureEach(results, statusKnowledge::removeStatuses);
        statusKnowledge.applyStatuses(results);
        for (AbilityResolution result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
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
        }
        captureEach(results, this::applyNominationPlacementEffects);
        captureEach(results, this::applyCommittedEffects);
        captureEach(results, one -> roleState.applyTransforms(one, events));
        captureEach(results, roleState::applyTeamChanges);
        captureEach(results, one -> roleState.applyRevivals(one, events));
        captureEach(results, roleState::applyRoleMemory);
        captureEach(results, roleState::applyMatchMemory);
        captureEach(results, statusKnowledge::applyKnowledge);
        captureEach(results, one -> lethal.applyExecutions(one, events));
        events.addAll(lethal.resolveLethalBatch(results, lethalCause, sourceRoles));
        return events;
    }

    private void publishEffects(List<AbilityResolution> results) {
        if (results.stream().anyMatch(result -> result.effects().hasSharedViewEffects())) {
            session.views().publishAll();
        } else {
            Set<UUID> recipients = new LinkedHashSet<>();
            for (var result : results) {
                recipients.add(result.intent().actorId());
                result.effects().knowledgeGrants().forEach(grant -> recipients.add(grant.recipient()));
                result.effects().observations().forEach(request -> recipients.add(request.observer()));
            }
            session.views().publishAffected(recipients);
        }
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
                    effect.ruleId(), effect.descriptionTranslationKey(), effect.ownerDeathExpiryAfterTick()));
            for (var effect : result.effects().executionRegistrationWins()) session.committedEffects().addExecutionRegistrationWin(
                new net.methanium.veiled.game.mechanics.effect.ExecutionRegistrationWinEffect(source, effect.registeredRoleId(),
                    effect.winningTeam(), effect.priority(), effect.ruleId(), effect.descriptionTranslationKey(),
                    effect.expiry(), effect.expiry() == net.methanium.veiled.game.mechanics.effect.CommittedEffectExpiry.END_OF_ROUND
                        ? session.round() : Integer.MAX_VALUE, session.currentTick()));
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
