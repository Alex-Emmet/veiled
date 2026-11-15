package net.methanium.veiled.game.prompt;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTargetValidator;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.history.PublicActionRecord;
import net.methanium.veiled.server.GameRuleException;

public final class PromptService {
    private final GameSession session;
    private final Map<UUID, PendingAbilityPrompt> prompts = new LinkedHashMap<>();
    private final Map<UUID, PromptAnswer> answers = new HashMap<>();
    private boolean discarded;

    public PromptService(GameSession session) { this.session = session; }
    public boolean hasPending() { return !prompts.isEmpty(); }
    public void discardForGameEnd() {
        discarded = true;
        prompts.clear();
        answers.clear();
    }
    public Collection<PendingAbilityPrompt> pending() { return List.copyOf(prompts.values()); }
    public boolean hasAnswer(UUID promptId) { return answers.containsKey(promptId); }
    public java.util.Optional<PromptAnswer> answerForAdministration(UUID id) {
        return java.util.Optional.ofNullable(answers.get(id));
    }

    public net.methanium.veiled.game.admin.AdminResult answerIfMissing(UUID owner, UUID id,
            AbilityTarget target, Runnable beforeCommit) {
        var prompt = prompts.get(id);
        if (prompt == null) return net.methanium.veiled.game.admin.AdminResult.unchanged("prompt_completed");
        if (!prompt.player().equals(owner)) throw new GameRuleException("PROMPT_NOT_OWNED");
        if (answers.containsKey(id)) return net.methanium.veiled.game.admin.AdminResult.unchanged("already_answered");
        requireHealthyResolution();
        if (!current(prompt)) throw new GameRuleException("STALE_ADMIN_DECISION");
        var actor = session.player(owner);
        var ability = session.findAbility(actor, prompt.abilityInstance());
        boolean valid = prompt.route() == PromptRoute.HYDRA_HOLDER_HANDOFF
            ? net.methanium.veiled.game.ability.TargetSpecValidator.valid(session, actor, prompt.targetSpec(), target)
            : AbilityTargetValidator.valid(session, actor, ability, prompt.targetSpec(), target);
        if (!valid) throw new GameRuleException("INVALID_TARGET");
        beforeCommit.run();
        answers.put(id, new PromptAnswer.Target(target));
        return net.methanium.veiled.game.admin.AdminResult.applied("prompt_answered");
    }

    public net.methanium.veiled.game.admin.AdminResult recoverIfMissing(UUID owner, UUID id, Runnable beforeCommit) {
        var prompt = prompts.get(id);
        if (prompt == null) return net.methanium.veiled.game.admin.AdminResult.unchanged("prompt_completed");
        if (!prompt.player().equals(owner)) throw new GameRuleException("PROMPT_NOT_OWNED");
        if (answers.containsKey(id)) return net.methanium.veiled.game.admin.AdminResult.unchanged("already_answered");
        requireHealthyResolution();
        if (!current(prompt)) throw new GameRuleException("STALE_ADMIN_DECISION");
        var actor = session.player(owner);
        var ability = session.findAbility(actor, prompt.abilityInstance());
        beforeCommit.run();
        var answer = timeoutPolicy(prompt, ability).resolve(new PromptTimeoutContext(session, prompt, actor, ability, true));
        if (answer.isEmpty()) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.UNAVAILABLE, "recovery_not_configured");
        answers.put(id, answer.get());
        return net.methanium.veiled.game.admin.AdminResult.applied("prompt_recovered");
    }

    public void settleAcceptedAnswers() {
        requireHealthyResolution();
        if (!prompts.isEmpty()) completeIfReady();
    }
    public void openBatch(Collection<PendingAbilityPrompt> batch) {
        if (discarded) return;
        for (PendingAbilityPrompt prompt : batch) validatePromptRecovery(prompt);
        for (PendingAbilityPrompt prompt : batch) prompts.put(prompt.promptId(), prompt);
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
        requireHealthyResolution();
        PendingAbilityPrompt prompt = prompts.get(promptId);
        if (prompt == null) throw new GameRuleException("UNKNOWN_PROMPT");
        if (!prompt.player().equals(player)) throw new GameRuleException("PROMPT_NOT_OWNED");
        if (answers.containsKey(promptId)) throw new GameRuleException("PROMPT_ALREADY_ANSWERED");
        var actor = session.player(player);
        if (!current(prompt)) throw new GameRuleException("UNKNOWN_PROMPT");
        AbilityInstance ability = session.findAbility(actor, prompt.abilityInstance());
        if (!(prompt.route() == PromptRoute.HYDRA_HOLDER_HANDOFF
                ? net.methanium.veiled.game.ability.TargetSpecValidator.valid(session, actor, prompt.targetSpec(), target)
                : AbilityTargetValidator.valid(session, actor, ability, prompt.targetSpec(), target))) {
            throw new GameRuleException("INVALID_TARGET");
        }
        session.adminDecisionProvenance().playerEdited(player, promptId);
        answers.put(promptId, new PromptAnswer.Target(target));
        completeIfReady();
    }

    public void skip(UUID player, UUID promptId) {
        requireHealthyResolution();
        PendingAbilityPrompt prompt = requireOwnedPrompt(player, promptId);
        if (answers.containsKey(promptId)) throw new GameRuleException("PROMPT_ALREADY_ANSWERED");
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

    public boolean tick(long tick) {
        if (session.resolution().status() == net.methanium.veiled.game.resolution.ResolutionStatus.FAILED) return false;
        if (prompts.isEmpty()) return false;
        boolean changed = false;
        for (PendingAbilityPrompt prompt : prompts.values()) {
            if (!current(prompt)) { answers.put(prompt.promptId(), new PromptAnswer.Skipped()); changed = true; continue; }
            if (answers.containsKey(prompt.promptId()) || prompt.timeoutTick() > tick && !session.choices().boundaryClosed()) continue;
            var actor = session.player(prompt.player());
            AbilityInstance ability = session.findAbility(actor, prompt.abilityInstance());
            var timeoutAnswer = timeoutPolicy(prompt, ability).resolve(
                new PromptTimeoutContext(session, prompt, actor, ability, session.choices().boundaryClosed()));
            if (timeoutAnswer.isEmpty()) continue;
            answers.put(prompt.promptId(), timeoutAnswer.get());
            session.audit("prompt_timeout", prompt.player() + ":" + ability.definition().id() + ":" + prompt.promptId());
            changed = true;
        }
        if (changed) completeIfReady();
        return changed;
    }

    private List<AbilityResolution> resolveCurrentBatch() {
        if (prompts.isEmpty()) return List.of();
        if (!answers.keySet().containsAll(prompts.keySet())) {
            throw new IllegalStateException("Cannot resolve incomplete prompt batch");
        }
        List<AbilityResolution> results = new ArrayList<>();
        for (PendingAbilityPrompt prompt : prompts.values()) {
            PromptAnswer answer = answers.get(prompt.promptId());
            if (!current(prompt)) continue;
            if (prompt.route() != PromptRoute.TRIGGER_NOW) {
                session.nightContinuations().accept(prompt, answer);
                continue;
            }
            if (answer instanceof PromptAnswer.Target target) {
                AbilityInstance ability = session.findAbility(
                    session.player(prompt.player()), prompt.abilityInstance());
                if (ability.definition().actionVisibility() == ActionVisibility.PUBLIC) {
                    session.ledger().publicAction(session.factContext(), new PublicActionRecord(
                        session.round(), session.currentTick(), prompt.player(),
                        ability.definition().id(), target.value()));
                }
                var execution = net.methanium.veiled.game.history.ActionExecutionId.create();
                session.adminDecisionProvenance().execution(prompt.player(), prompt.promptId(), execution);
                results.add(session.executeTriggered(
                    new AbilityIntent(prompt.player(), prompt.abilityInstance(), target.value()), prompt.trigger(), execution));
            }
        }
        prompts.clear();
        answers.clear();
        return List.copyOf(results);
    }

    public int forceResolveAccordingToPolicy() {
        requireHealthyResolution();
        int resolved = 0;
        for (PendingAbilityPrompt prompt : prompts.values()) {
            if (answers.containsKey(prompt.promptId())) continue;
            if (!current(prompt)) { answers.put(prompt.promptId(), new PromptAnswer.Skipped()); resolved++; continue; }
            var actor = session.player(prompt.player());
            var ability = session.findAbility(actor, prompt.abilityInstance());
            var answer = timeoutPolicy(prompt, ability).resolve(
                new PromptTimeoutContext(session, prompt, actor, ability, true));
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
        session.resolution().completePromptLayer(resolveCurrentBatch());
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
            session.resolution().completePromptLayer(resolveCurrentBatch());
        }
    }

    private void requireHealthyResolution() {
        if (session.resolution().status() == net.methanium.veiled.game.resolution.ResolutionStatus.FAILED) {
            throw new GameRuleException("RESOLUTION_FAILED");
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
