package net.methanium.veiled.game.mechanics.prompt;

import net.methanium.veiled.game.participant.admin.AdminResult;
import net.methanium.veiled.game.participant.player.GamePlayer;

import net.methanium.veiled.game.session.state.*;


import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.history.action.PublicActionRecord;
import net.methanium.veiled.game.mechanics.choice.ChoiceRecoveryReason;
import net.methanium.veiled.game.session.error.GameRuleException;

public final class PromptService {
    private final GameSession session;
    private final AbilityExecutor executor;
    private final Map<UUID, PendingAbilityPrompt> prompts = new LinkedHashMap<>();
    private final Map<UUID, PromptAnswer> answers = new HashMap<>();
    private boolean discarded;

    public PromptService(GameSession session, AbilityExecutor executor) {
        this.session = session;
        this.executor = executor;
    }
    public boolean hasPending() { return !prompts.isEmpty(); }
    public void discardForGameEnd() {
        discarded = true;
        prompts.clear();
        answers.clear();
    }
    public Collection<PendingAbilityPrompt> pending() { return List.copyOf(prompts.values()); }
    public PendingAbilityPrompt pending(UUID id) { return prompts.get(id); }
    public boolean canAnswer(UUID owner, UUID promptId) {
        var prompt = prompts.get(promptId);
        return prompt != null && prompt.player().equals(owner) && !hasAnswer(promptId) && current(prompt)
            && !session.paused() && session.phase() != MatchPhase.GAME_END && session.resolution().acceptsPromptInput();
    }

    public boolean hasAnswer(UUID promptId) { return answers.containsKey(promptId); }
    public java.util.Optional<PromptAnswer> answerForAdministration(UUID id) {
        return java.util.Optional.ofNullable(answers.get(id));
    }

    public AdminResult answerIfMissing(UUID owner, UUID id,
            AbilityTarget target, Runnable beforeCommit) {
        var pending = administrativePrompt(owner, id);
        if (pending == null) return completedAdministrativePrompt(id);
        boolean valid = pending.prompt().route() == PromptRoute.HYDRA_HOLDER_HANDOFF
            ? net.methanium.veiled.game.mechanics.ability.target.TargetSpecValidator.valid(
                session, pending.actor(), pending.prompt().targetSpec(), target)
            : AbilityTargetValidator.valid(session, pending.actor(), pending.ability(), pending.prompt().targetSpec(), target);
        if (!valid) throw new GameRuleException("INVALID_TARGET");
        beforeCommit.run();
        answers.put(id, new PromptAnswer.Target(target));
        return AdminResult.applied("prompt_answered");
    }

    public AdminResult recoverIfMissing(UUID owner, UUID id, Runnable beforeCommit) {
        var pending = administrativePrompt(owner, id);
        if (pending == null) return completedAdministrativePrompt(id);
        beforeCommit.run();
        var answer = timeoutPolicy(pending.prompt(), pending.ability()).resolve(
            new PromptTimeoutContext(session, pending.prompt(), pending.actor(), pending.ability(), ChoiceRecoveryReason.ADMINISTRATOR));
        if (answer.isEmpty()) return AdminResult.rejected(
            AdminResult.Code.UNAVAILABLE, "recovery_not_configured");
        answers.put(id, answer.get());
        return AdminResult.applied("prompt_recovered");
    }

    private record AdministrativePrompt(PendingAbilityPrompt prompt, GamePlayer actor, AbilityInstance ability) {}

    private AdministrativePrompt administrativePrompt(UUID owner, UUID id) {
        var prompt = prompts.get(id);
        if (prompt == null) return null;
        if (!prompt.player().equals(owner)) throw new GameRuleException("PROMPT_NOT_OWNED");
        if (answers.containsKey(id)) return null;
        session.resolution().requirePromptInput();
        if (!current(prompt)) throw new GameRuleException("STALE_ADMIN_DECISION");
        var actor = session.player(owner);
        return new AdministrativePrompt(prompt, actor, session.findAbility(actor, prompt.abilityInstance()));
    }

    private AdminResult completedAdministrativePrompt(UUID id) {
        return AdminResult.unchanged(prompts.containsKey(id) ? "already_answered" : "prompt_completed");
    }

    public void settleAcceptedAnswers() {
        session.resolution().requirePromptInput();
        if (!prompts.isEmpty()) completeIfReady();
    }
    public void openBatch(Collection<PendingAbilityPrompt> batch) {
        if (discarded) return;
        for (PendingAbilityPrompt prompt : batch) validatePromptRecovery(prompt);
        for (PendingAbilityPrompt prompt : batch) {
            prompts.put(prompt.promptId(), session.phase() == MatchPhase.NIGHT_RESOLUTION
                ? prompt.withTimeoutTick(Long.MAX_VALUE) : prompt);
        }
    }

    private void validatePromptRecovery(PendingAbilityPrompt prompt) {
        var actor = session.player(prompt.player());
        AbilityInstance ability = session.findAbility(actor, prompt.abilityInstance());
        if (choiceRequirement(prompt, ability) != ChoiceRequirement.REQUIRED) return;
        var policy = timeoutPolicy(prompt, ability);
        if (!policy.guaranteesDisconnectedRecovery())
            throw new IllegalStateException("Required prompt " + ability.definition().id() + " has no disconnect recovery");
        if (!policy.supportsDisconnectedRecovery(prompt.targetSpec().kind()))
            throw new IllegalStateException("Prompt recovery for " + ability.definition().id() + " does not support "
                + prompt.targetSpec().kind());
    }

    public void answer(UUID player, UUID promptId, AbilityTarget target) {
        PendingAbilityPrompt prompt = requireOpenPrompt(player, promptId);
        var actor = session.player(player);
        if (!current(prompt)) throw new GameRuleException("UNKNOWN_PROMPT");
        AbilityInstance ability = session.findAbility(actor, prompt.abilityInstance());
        if (!(prompt.route() == PromptRoute.HYDRA_HOLDER_HANDOFF
                ? net.methanium.veiled.game.mechanics.ability.target.TargetSpecValidator.valid(session, actor, prompt.targetSpec(), target)
                : AbilityTargetValidator.valid(session, actor, ability, prompt.targetSpec(), target))) {
            throw new GameRuleException("INVALID_TARGET");
        }
        session.adminDecisionProvenance().playerEdited(player, promptId);
        answers.put(promptId, new PromptAnswer.Target(target));
        completeIfReady();
    }

    public void skip(UUID player, UUID promptId) {
        PendingAbilityPrompt prompt = requireOpenPrompt(player, promptId);
        if (!current(prompt)) throw new GameRuleException("UNKNOWN_PROMPT");
        var actor = session.player(player);
        AbilityInstance ability = session.findAbility(actor, prompt.abilityInstance());
        if (choiceRequirement(prompt, ability) == ChoiceRequirement.REQUIRED) {
            throw new GameRuleException("PROMPT_REQUIRES_CHOICE");
        }
        session.adminDecisionProvenance().playerEdited(player, promptId);
        answers.put(prompt.promptId(), new PromptAnswer.Skipped());
        completeIfReady();
    }

    private PendingAbilityPrompt requireOpenPrompt(UUID player, UUID promptId) {
        session.resolution().requirePromptInput();
        PendingAbilityPrompt prompt = requireOwnedPrompt(player, promptId);
        if (answers.containsKey(promptId)) throw new GameRuleException("PROMPT_ALREADY_ANSWERED");
        return prompt;
    }

    public boolean tick(long tick) {
        if (!session.resolution().acceptsPromptInput()) return false;
        if (prompts.isEmpty()) return false;
        boolean changed = false;
        for (PendingAbilityPrompt prompt : prompts.values()) {
            if (!current(prompt)) { answers.put(prompt.promptId(), new PromptAnswer.Skipped()); changed = true; continue; }
            boolean untimed = prompt.timeoutTick() == Long.MAX_VALUE && session.phase() == MatchPhase.NIGHT_RESOLUTION;
            if (answers.containsKey(prompt.promptId()) || !untimed && prompt.timeoutTick() > tick) continue;
            var actor = session.player(prompt.player());
            AbilityInstance ability = session.findAbility(actor, prompt.abilityInstance());
            var policy = timeoutPolicy(prompt, ability);
            var context = new PromptTimeoutContext(session, prompt, actor, ability, actor.connected()
                ? ChoiceRecoveryReason.DEADLINE : ChoiceRecoveryReason.DISCONNECT);
            java.util.Optional<PromptAnswer> timeoutAnswer;
            if (!untimed) {
                timeoutAnswer = policy.resolve(context);
            } else if (!actor.connected()) {
                timeoutAnswer = PromptTimeoutPolicies.randomLegalTarget(context);
            } else if (policy == PromptTimeoutPolicies.WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE
                    && PromptTimeoutPolicies.validPlayerCandidates(context).isEmpty()) {
                timeoutAnswer = java.util.Optional.of(new PromptAnswer.Skipped());
            } else {
                continue;
            }
            if (timeoutAnswer.isEmpty()) continue;
            answers.put(prompt.promptId(), timeoutAnswer.get());
            String event = !untimed ? "prompt_timeout" : actor.connected() ? "prompt_impossible" : "prompt_disconnect_recovery";
            session.audit(event, prompt.player() + ":" + ability.definition().id() + ":" + prompt.promptId());
            changed = true;
        }
        if (changed) completeIfReady();
        return changed;
    }

    private record AnsweredPrompt(PendingAbilityPrompt prompt, PromptAnswer answer) {}

    private ExactWork<List<AbilityResolution>> resolveCurrentBatch() {
        if (!answers.keySet().containsAll(prompts.keySet())) {
            throw new IllegalStateException("Cannot resolve incomplete prompt batch");
        }
        var batch = prompts.values().stream().map(prompt -> new AnsweredPrompt(prompt, answers.get(prompt.promptId()))).toList();
        prompts.clear();
        answers.clear();
        return ExactWork.sequence(batch, accepted -> {
            var prompt = accepted.prompt();
            var answer = accepted.answer();
            if (!current(prompt)) return ExactWork.completed(null);
            if (prompt.route() != PromptRoute.TRIGGER_NOW) {
                session.nightContinuations().accept(prompt, answer);
                return ExactWork.completed(null);
            }
            if (!(answer instanceof PromptAnswer.Target target)) return ExactWork.completed(null);

            var ability = session.findAbility(session.player(prompt.player()), prompt.abilityInstance());
            if (ability.definition().actionVisibility() == ActionVisibility.PUBLIC) {
                session.ledger().publicAction(session.factContext(), new PublicActionRecord(
                    session.round(), session.currentTick(), prompt.player(), ability.definition().id(), target.value()));
            }
            var execution = net.methanium.veiled.game.history.action.ActionExecutionId.create();
            session.adminDecisionProvenance().execution(prompt.player(), prompt.promptId(), execution);
            return executor.begin(new AbilityIntent(prompt.player(), prompt.abilityInstance(), target.value()),
                prompt.trigger(), execution);
        });
    }

    public int forceResolveAccordingToPolicy() {
        session.resolution().requirePromptInput();
        int resolved = 0;
        for (PendingAbilityPrompt prompt : prompts.values()) {
            if (answers.containsKey(prompt.promptId())) continue;
            if (!current(prompt)) { answers.put(prompt.promptId(), new PromptAnswer.Skipped()); resolved++; continue; }
            var actor = session.player(prompt.player());
            var ability = session.findAbility(actor, prompt.abilityInstance());
            var answer = timeoutPolicy(prompt, ability).resolve(
                new PromptTimeoutContext(session, prompt, actor, ability, ChoiceRecoveryReason.ADMINISTRATOR));
            if (answer.isEmpty()) continue;
            answers.put(prompt.promptId(), answer.get());
            session.audit("prompt_force_recovery", prompt.player() + ":" + ability.definition().id() + ":" + prompt.promptId());
            resolved++;
        }
        if (resolved > 0) completeIfReady();
        return resolved;
    }

    /** Administrator override that may discard required choices. */
    public int abortPendingResolution() {
        if (prompts.isEmpty()) return 0;
        int forced = 0;
        for (PendingAbilityPrompt prompt : prompts.values()) {
            if (answers.containsKey(prompt.promptId())) continue;
            answers.put(prompt.promptId(), new PromptAnswer.Skipped());
            session.audit("prompt_admin_abort", prompt.player() + ":" + prompt.abilityInstance() + ":" + prompt.promptId());
            forced++;
        }
        session.resolution().completePromptEvaluation(resolveCurrentBatch());
        return forced;
    }

    private PendingAbilityPrompt requireOwnedPrompt(UUID player, UUID promptId) {
        PendingAbilityPrompt prompt = prompts.get(promptId);
        if (prompt == null) throw new GameRuleException("UNKNOWN_PROMPT");
        if (!prompt.player().equals(player)) throw new GameRuleException("PROMPT_NOT_OWNED");
        return prompt;
    }

    private void completeIfReady() {
        if (answers.keySet().containsAll(prompts.keySet())) {
            session.resolution().completePromptEvaluation(resolveCurrentBatch());
        }
    }


    private boolean current(PendingAbilityPrompt prompt) {
        var player = session.player(prompt.player());
        return player.roleGeneration() == prompt.ownerRoleGeneration()
            && (prompt.route() == PromptRoute.TRIGGER_NOW || player.alive())
            && player.abilities().stream().anyMatch(value -> value.instanceId().equals(prompt.abilityInstance()));
    }

    private PromptTimeoutPolicy timeoutPolicy(PendingAbilityPrompt prompt, AbilityInstance ability) {
        return prompt.route() == PromptRoute.TRIGGER_NOW ? ability.definition().promptTimeoutPolicy() : PromptTimeoutPolicies.SKIP;
    }

    private ChoiceRequirement choiceRequirement(PendingAbilityPrompt prompt, AbilityInstance ability) {
        return prompt.route() == PromptRoute.HYDRA_HOLDER_HANDOFF ? ChoiceRequirement.REQUIRED : ability.definition().choiceRequirement();
    }
}
