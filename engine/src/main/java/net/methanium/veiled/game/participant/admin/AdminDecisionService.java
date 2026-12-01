package net.methanium.veiled.game.participant.admin;

import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.action.night.CollectiveNightActionService;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.mechanics.choice.DeferredChoiceService;
import net.methanium.veiled.game.mechanics.prompt.PromptAnswer;
import net.methanium.veiled.game.mechanics.prompt.PromptRoute;
import net.methanium.veiled.game.mechanics.resolution.ResolutionStatus;
import net.methanium.veiled.game.session.error.GameRuleException;

public final class AdminDecisionService {
    public record Descriptor(AdminDecisionRef reference, TargetSpec targetSpec, boolean missing, String abilityId) {}
    public record Pending(UUID token, Descriptor descriptor) {}
    private final GameSession session;
    private final AdminDecisionTokens tokens = new AdminDecisionTokens();

    public AdminDecisionService(GameSession session) { this.session = session; }

    public AdminResult forceNightProgress(AdminActor actor) {
        session.host().requireOwnerThread();
        Objects.requireNonNull(actor);
        if (session.paused()) return AdminResult.rejected(AdminResult.Code.LOCKED, "match_paused");

        var result = new AdminResult[1];
        session.views().mutate(() -> result[0] = forceNightProgressInMutation(actor));
        return result[0];
    }

    private AdminResult forceNightProgressInMutation(AdminActor actor) {
        var phase = session.phase();
        var selection = phase == MatchPhase.NIGHT_SELECTION;
        if (selection) {
            if (!session.resolution().stable() || session.actions().inputsFrozen())
                return AdminResult.rejected(AdminResult.Code.LOCKED, "night_input_locked");
        } else if (phase != MatchPhase.NIGHT_RESOLUTION || !session.resolution().acceptsPromptInput()
                || !session.prompts().hasPending()) {
            return AdminResult.rejected(AdminResult.Code.UNAVAILABLE, "not_waiting_for_night_input");
        }

        boolean changed = false;
        var candidates = selection ? pendingNightInPolicyOrder() : pendingPromptsInPolicyOrder();
        for (var candidate : candidates) {
            if (session.phase() != phase) break;
            var owner = candidate.descriptor().reference().owner();
            var applied = selection ? emergencySkip(actor, owner, candidate.token())
                : recover(actor, owner, candidate.token());
            changed |= applied.changed();
            if (applied.code() == AdminResult.Code.FAILED)
                return new AdminResult(applied.code(), changed, applied.detail());
        }
        if (selection && session.phase() == phase) {
            if (!session.resolution().stable() || !session.actions().allNightPlayersReady())
                return new AdminResult(AdminResult.Code.PENDING, changed, "night_input_remains");
            session.closeReadyNightForAdministration();
            return AdminResult.applied("night_closed");
        }
        if (session.phase() == phase && session.prompts().hasPending())
            return new AdminResult(AdminResult.Code.PENDING, changed, "prompt_input_remains");
        return changed ? AdminResult.applied("prompt_recovery_applied")
            : AdminResult.unchanged("no_recoverable_missing_decisions");
    }

    private List<Pending> pendingNightInPolicyOrder() {
        var abilities = new HashMap<UUID, List<Pending>>();
        var collective = new HashMap<UUID, Pending>();
        for (var pending : pending(null)) {
            if (pending.descriptor().reference() instanceof AdminDecisionRef.Night night) {
                if (night.kind() == AdminDecisionRef.NightKind.ABILITY)
                    abilities.computeIfAbsent(night.owner(), ignored -> new ArrayList<>()).add(pending);
                else collective.put(night.instanceId(), pending);
            }
        }
        var ordered = new ArrayList<Pending>();
        for (var player : session.players()) {
            var owned = abilities.get(player.id());
            if (owned != null) ordered.addAll(owned);
        }
        for (var decision : session.collectiveNightActions().adminSnapshot()) {
            var pending = collective.get(decision.instanceId());
            if (pending != null) ordered.add(pending);
        }
        return ordered;
    }

    private List<Pending> pendingPromptsInPolicyOrder() {
        return session.prompts().pending().stream()
            .filter(prompt -> session.prompts().canAnswer(prompt.player(), prompt.promptId()))
            .map(prompt -> issue(new AdminDecisionRef.Prompt(session.matchId().value(), prompt.player(),
                prompt.promptId(), prompt.ownerRoleGeneration())))
            .toList();
    }

    // Inspection derives effective input state without normalizing live selections.
    public List<Pending> pending(UUID ownerFilter) {
        var references = new ArrayList<AdminDecisionRef>();
        UUID match = session.matchId().value();
        for (var owner : session.playersBySeat()) {
            if (ownerFilter != null && !owner.id().equals(ownerFilter)) continue;
            if (session.phase() == MatchPhase.NIGHT_SELECTION && !session.actions().inputsFrozen()
                    && !session.actions().nightSelectionLocked(owner.id())) {
                for (var ability : owner.abilities()) {
                    if (ability.definition().actionWindow() == ActionWindow.NIGHT
                            && session.actions().peekNightDecisionState(owner, ability) == NightDecisionState.UNRESOLVED)
                        references.add(new AdminDecisionRef.Night(match, owner.id(), AdminDecisionRef.NightKind.ABILITY,
                            ability.instanceId(), session.actions().selectionWindowId(), session.round(),
                            owner.roleGeneration(), owner.lifeRevision()));
                }
                for (var decision : session.collectiveNightActions().adminSnapshot()) {
                    if (decision.participant().equals(owner.id()) && !session.collectiveNightActions().selectionLocked(owner.id())
                            && session.collectiveNightActions().peekDecisionState(owner.id(), decision.instanceId()) == NightDecisionState.UNRESOLVED)
                        references.add(new AdminDecisionRef.Night(match, owner.id(), AdminDecisionRef.NightKind.COLLECTIVE,
                            decision.instanceId(), session.actions().selectionWindowId(), session.round(),
                            owner.roleGeneration(), owner.lifeRevision()));
                }
            }
            for (var prompt : session.prompts().pending()) {
                if (prompt.player().equals(owner.id()) && !session.prompts().hasAnswer(prompt.promptId())
                        && owner.roleGeneration() == prompt.ownerRoleGeneration()
                        && owner.abilities().stream().anyMatch(ability -> ability.instanceId().equals(prompt.abilityInstance()))
                        && (prompt.route() == PromptRoute.TRIGGER_NOW || owner.alive()))
                    references.add(new AdminDecisionRef.Prompt(match, owner.id(), prompt.promptId(), prompt.ownerRoleGeneration()));
            }
            for (var choice : session.choices().pending()) {
                if (session.choices().canAnswer(owner.id(), choice.id(), session.currentTick()))
                    references.add(new AdminDecisionRef.Deferred(match, owner.id(), choice.id(), choice.input().ownerRoleGeneration()));
            }
        }
        return references.stream().map(this::issue).toList();
    }

    private Pending issue(AdminDecisionRef reference) {
        return new Pending(tokens.issue(reference), describeReference(reference));
    }

    public Descriptor describe(UUID owner, UUID token) { return describeReference(tokens.require(token, owner)); }

    private Descriptor describeReference(AdminDecisionRef reference) {
        if (!session.matchId().value().equals(reference.matchId())) throw new GameRuleException("STALE_MATCH");
        var owner = session.requireParticipant(reference.owner());
        return switch (reference) {
            case AdminDecisionRef.Night night -> {
                if (session.phase() != MatchPhase.NIGHT_SELECTION || session.round() != night.round()
                        || !session.actions().selectionWindowId().equals(night.windowId()))
                    throw new GameRuleException("STALE_ACTION_WINDOW");
                if (owner.roleGeneration() != night.roleGeneration() || owner.lifeRevision() != night.lifeRevision())
                    throw new GameRuleException("STALE_ADMIN_DECISION");
                if (session.actions().inputsFrozen() || session.actions().nightSelectionLocked(owner.id()))
                    throw new GameRuleException("NIGHT_CHOICES_LOCKED");
                if (night.kind() == AdminDecisionRef.NightKind.ABILITY) {
                    var ability = owner.abilities().stream().filter(value -> value.instanceId().equals(night.instanceId()))
                        .findFirst().orElseThrow(() -> new GameRuleException("STALE_ADMIN_DECISION"));
                    yield new Descriptor(reference, ability.definition().effectiveTargetSpec(new TargetSpecContext(session, owner, ability)),
                        session.actions().peekNightDecisionState(owner, ability) == NightDecisionState.UNRESOLVED, ability.definition().id());
                }
                if (session.collectiveNightActions().adminSnapshot().stream().noneMatch(value -> value.instanceId().equals(night.instanceId())
                        && value.participant().equals(owner.id()))) throw new GameRuleException("STALE_ADMIN_DECISION");
                if (session.collectiveNightActions().selectionLocked(owner.id())) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
                yield new Descriptor(reference, CollectiveNightActionService.HYDRA_TARGETS,
                    session.collectiveNightActions().peekDecisionState(owner.id(), night.instanceId()) == NightDecisionState.UNRESOLVED, "hydra_consensus");
            }
            case AdminDecisionRef.Prompt input -> {
                if (owner.roleGeneration() != input.acquiredRoleGeneration()) throw new GameRuleException("STALE_ADMIN_DECISION");
                var prompt = session.prompts().pending().stream().filter(value -> value.promptId().equals(input.promptId())).findFirst().orElse(null);
                if (prompt == null) yield new Descriptor(reference, null, false, "");
                if (!prompt.player().equals(owner.id()) || prompt.ownerRoleGeneration() != input.acquiredRoleGeneration()
                        || prompt.route() != PromptRoute.TRIGGER_NOW && !owner.alive()) throw new GameRuleException("STALE_ADMIN_DECISION");
                var ability = owner.abilities().stream().filter(value -> value.instanceId().equals(prompt.abilityInstance()))
                    .findFirst().orElseThrow(() -> new GameRuleException("STALE_ADMIN_DECISION"));
                yield new Descriptor(reference, prompt.targetSpec(), !session.prompts().hasAnswer(prompt.promptId()),
                    ability.definition().id());
            }
            case AdminDecisionRef.Deferred input -> {
                var choice = session.choices().obligations().stream().filter(value -> value.id().equals(input.choiceId()))
                    .findFirst().orElseThrow(() -> new GameRuleException("STALE_ADMIN_DECISION"));
                if (!choice.owner().equals(owner.id()) || choice.input().ownerRoleGeneration() != input.acquiredRoleGeneration())
                    throw new GameRuleException("STALE_ADMIN_DECISION");
                boolean missing = choice.state() == DeferredChoiceService.State.OPEN;
                if (missing && choice.rolePolicy() == DeferredChoiceService.RolePolicy.REQUIRE_ORIGINAL_ROLE
                        && owner.roleGeneration() != input.acquiredRoleGeneration()) throw new GameRuleException("STALE_ADMIN_DECISION");
                if (missing && !session.choices().canAnswer(owner.id(), choice.id(), session.currentTick()))
                    throw new GameRuleException("NIGHT_CHOICES_LOCKED");
                yield new Descriptor(reference, choice.input().targetSpec(), missing, choice.capability().definition().id());
            }
        };
    }

    public AdminResult choose(AdminActor actor, UUID owner, UUID token, Supplier<AbilityTarget> parser) {
        return apply(actor, owner, token, parser, false, false);
    }
    public AdminResult recover(AdminActor actor, UUID owner, UUID token) {
        return apply(actor, owner, token, null, true, false);
    }
    public AdminResult emergencySkip(AdminActor actor, UUID owner, UUID token) {
        return apply(actor, owner, token, null, true, true);
    }

    private AdminResult apply(AdminActor actor, UUID owner, UUID token, Supplier<AbilityTarget> parser,
            boolean recover, boolean emergency) {
        java.util.Objects.requireNonNull(actor);
        var descriptor = describe(owner, token);
        if (!descriptor.missing()) return AdminResult.unchanged("already_answered");
        if (session.resolution().status() == ResolutionStatus.FAILED)
            return AdminResult.rejected(AdminResult.Code.FAILED, "resolution_failed");
        if (descriptor.reference() instanceof AdminDecisionRef.Night && !session.resolution().stable())
            return AdminResult.rejected(AdminResult.Code.LOCKED, "resolution_unsettled");
        AbilityTarget target = recover ? null : java.util.Objects.requireNonNull(parser.get());
        AdminResult[] result = { AdminResult.unchanged("not_applied") };
        boolean[] started = { false };
        Runnable beforeCommit = () -> started[0] = true;
        session.views().mutate(() -> {
            try {
                result[0] = switch (descriptor.reference()) {
                    case AdminDecisionRef.Night input -> {
                        if (input.kind() == AdminDecisionRef.NightKind.ABILITY)
                            yield recover ? session.actions().passNightIfMissing(owner, input.instanceId(), emergency, beforeCommit)
                                : session.actions().selectNightIfMissing(owner, input.instanceId(), target, beforeCommit);
                        if (!recover) yield session.collectiveNightActions().selectIfMissing(owner, input.instanceId(), target, beforeCommit);
                        yield emergency ? session.collectiveNightActions().forceSkipIfMissing(owner, input.instanceId(), beforeCommit)
                            : AdminResult.rejected(AdminResult.Code.UNAVAILABLE, "recovery_not_configured");
                    }
                    case AdminDecisionRef.Prompt input -> recover
                        ? session.prompts().recoverIfMissing(owner, input.promptId(), beforeCommit)
                        : session.prompts().answerIfMissing(owner, input.promptId(), target, beforeCommit);
                    case AdminDecisionRef.Deferred input -> recover
                        ? session.choices().recoverIfMissing(owner, input.choiceId(), beforeCommit)
                        : session.choices().confirmIfMissing(owner, input.choiceId(), target, beforeCommit);
                };
                if (!result[0].changed()) return;
                PromptAnswer answer = switch (descriptor.reference()) {
                    case AdminDecisionRef.Night ignored -> recover ? new PromptAnswer.Skipped() : new PromptAnswer.Target(target);
                    case AdminDecisionRef.Prompt input -> session.prompts().answerForAdministration(input.promptId()).orElseThrow();
                    case AdminDecisionRef.Deferred input -> session.choices().obligations().stream()
                        .filter(value -> value.id().equals(input.choiceId())).findFirst().orElseThrow().answer();
                };
                session.adminDecisionProvenance().accepted(actor, descriptor.reference(),
                    answer instanceof PromptAnswer.Target selected ? selected.value() : null, answer instanceof PromptAnswer.Skipped);
                session.audit("admin_decision", actor + ":" + owner + ":" + token + ":" + result[0].detail());
                if (descriptor.reference() instanceof AdminDecisionRef.Prompt) session.prompts().settleAcceptedAnswers();
                else if (descriptor.reference() instanceof AdminDecisionRef.Deferred) session.resolution().pump();
                if (session.resolution().status() == ResolutionStatus.FAILED)
                    result[0] = new AdminResult(AdminResult.Code.FAILED, true, "decision_accepted_resolution_failed");
                if (descriptor.reference() instanceof AdminDecisionRef.Night) session.views().publish(owner);
                else session.views().publishAll();
            } catch (RuntimeException failure) {
                if (started[0]) session.resolution().failAdministrativeMutation(failure);
                throw failure;
            }
        });
        return result[0];
    }
}
