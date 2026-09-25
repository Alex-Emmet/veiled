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

    public PromptService(GameSession session) { this.session = session; }
    public boolean hasPending() { return !prompts.isEmpty(); }
    public Collection<PendingAbilityPrompt> pending() { return List.copyOf(prompts.values()); }
    public boolean hasAnswer(UUID promptId) { return answers.containsKey(promptId); }
    public void openBatch(Collection<PendingAbilityPrompt> batch) { batch.forEach(prompt -> prompts.put(prompt.promptId(), prompt)); }

    public void resolveCurrentBatchForTesting() {
        if (!prompts.isEmpty() && answers.keySet().containsAll(prompts.keySet())) {
            session.resolution().completePromptLayer(resolveCurrentBatch());
        }
    }

    public void answer(UUID player, UUID promptId, AbilityTarget target) {
        PendingAbilityPrompt prompt = prompts.get(promptId);
        if (prompt == null) throw new GameRuleException("Unknown prompt");
        if (!prompt.player().equals(player)) throw new GameRuleException("Prompt does not belong to player");
        if (answers.containsKey(promptId)) throw new GameRuleException("Prompt already answered");
        if (prompt.choiceRequirement() == ChoiceRequirement.OPTIONAL
                && prompt.deadlineTick() <= session.currentTick()) {
            throw new GameRuleException("Prompt expired");
        }
        var actor = session.player(player);
        AbilityInstance ability = session.findAbility(actor, prompt.abilityInstance());
        if (!AbilityTargetValidator.valid(session, actor, ability, prompt.targetSpec(), target)) {
            throw new GameRuleException("Invalid prompt target");
        }
        answers.put(promptId, new PromptAnswer.Target(target));
        completeIfReady();
    }

    public void skip(UUID player, UUID promptId) {
        PendingAbilityPrompt prompt = requireOwnedPrompt(player, promptId);
        if (answers.containsKey(promptId)) throw new GameRuleException("Prompt already answered");
        if (prompt.choiceRequirement() == ChoiceRequirement.REQUIRED) {
            throw new GameRuleException("Prompt requires a choice");
        }
        answers.put(prompt.promptId(), new PromptAnswer.Skipped());
        completeIfReady();
    }

    public boolean tick(long tick) {
        if (prompts.isEmpty()) return false;
        boolean changed = false;
        for (PendingAbilityPrompt prompt : prompts.values()) {
<<<<<<< HEAD
            if (answers.containsKey(prompt.promptId()) || prompt.deadlineTick() > tick) continue;
            PromptAnswer answer;
            try {
                answer = timeoutAnswer(prompt);
            } catch (RuntimeException exception) {
                session.audit("prompt_timeout_failure", prompt.promptId() + ":" + exception.getClass().getSimpleName());
                answer = new PromptAnswer.Skipped();
=======
            if (prompt.choiceRequirement() == ChoiceRequirement.OPTIONAL
                    && prompt.deadlineTick() <= tick && !answers.containsKey(prompt.promptId())) {
                answers.put(prompt.promptId(), new PromptAnswer.Skipped());
                changed = true;
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
            }
            answers.put(prompt.promptId(), answer);
            session.audit("prompt_timeout", prompt.promptId() + ":" + prompt.player() + ":" + answer);
            changed = true;
        }
        if (changed) completeIfReady();
        return changed;
    }

    private PromptAnswer timeoutAnswer(PendingAbilityPrompt prompt) {
        var actor = session.player(prompt.player());
        AbilityInstance ability = session.findAbility(actor, prompt.abilityInstance());
        PromptAnswer answer = ability.definition().promptTimeoutPolicy().resolve(
            new PromptTimeoutContext(session, prompt, actor, ability));
        if (answer instanceof PromptAnswer.Target target
                && !AbilityTargetValidator.valid(session, actor, ability, prompt.targetSpec(), target.value())) {
            session.audit("prompt_timeout_invalid_target", prompt.promptId().toString());
            return new PromptAnswer.Skipped();
        }
        return answer == null ? new PromptAnswer.Skipped() : answer;
    }

    private List<AbilityResolution> resolveCurrentBatch() {
        if (prompts.isEmpty()) return List.of();
        if (!answers.keySet().containsAll(prompts.keySet())) {
            throw new IllegalStateException("Cannot resolve incomplete prompt batch");
        }
        List<AbilityResolution> results = new ArrayList<>();
        for (PendingAbilityPrompt prompt : prompts.values()) {
            PromptAnswer answer = answers.get(prompt.promptId());
            if (answer instanceof PromptAnswer.Target target) {
                AbilityInstance ability = session.findAbility(
                    session.player(prompt.player()), prompt.abilityInstance());
                if (ability.definition().actionVisibility() == ActionVisibility.PUBLIC) {
                    session.ledger().publicAction(new PublicActionRecord(
                        session.round(), session.currentTick(), prompt.player(),
                        ability.definition().id(), target.value()));
                }
                results.add(session.executeTriggered(
                    new AbilityIntent(prompt.player(), prompt.abilityInstance(), target.value()), prompt.trigger()));
            }
        }
        prompts.clear();
        answers.clear();
        return List.copyOf(results);
    }

    public int forceResolvePending() {
        if (prompts.isEmpty()) return 0;
        int forced = 0;
        for (PendingAbilityPrompt prompt : prompts.values()) {
            if (answers.containsKey(prompt.promptId())) continue;
            answers.put(prompt.promptId(), new PromptAnswer.Skipped());
            session.audit("prompt_force_skip", prompt.player() + ":" + prompt.abilityInstance() + ":" + prompt.promptId());
            forced++;
        }
        session.resolution().completePromptLayer(resolveCurrentBatch());
        return forced;
    }

    private PendingAbilityPrompt requireOwnedPrompt(UUID player, UUID promptId) {
        PendingAbilityPrompt prompt = prompts.get(promptId);
        if (prompt == null) throw new GameRuleException("Unknown prompt");
        if (!prompt.player().equals(player)) throw new GameRuleException("Prompt does not belong to player");
        return prompt;
    }

    private void completeIfReady() {
        if (answers.keySet().containsAll(prompts.keySet())) {
            session.resolution().completePromptLayer(resolveCurrentBatch());
        }
    }
}
