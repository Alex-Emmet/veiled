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
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.server.GameRuleException;

public final class PromptService {
    private final GameSession session;
    private final Map<UUID, PendingAbilityPrompt> prompts = new LinkedHashMap<>();
    private final Map<UUID, AbilityTarget> answers = new HashMap<>();

    public PromptService(GameSession session) { this.session = session; }
    public boolean hasPending() { return !prompts.isEmpty(); }
    public Collection<PendingAbilityPrompt> pending() { return List.copyOf(prompts.values()); }
    public void openBatch(Collection<PendingAbilityPrompt> batch) { batch.forEach(prompt -> prompts.put(prompt.promptId(), prompt)); }

    public void answer(UUID player, UUID promptId, AbilityTarget target) {
        PendingAbilityPrompt prompt = prompts.get(promptId);
        if (prompt == null) throw new GameRuleException("Unknown prompt");
        if (!prompt.player().equals(player)) throw new GameRuleException("Prompt does not belong to player");
        var actor = session.player(player);
        AbilityInstance ability = session.findAbility(actor, prompt.abilityInstance());
        if (!ability.definition().targetRule().valid(new net.methanium.veiled.game.ability.TargetValidationContext(
                session, actor, ability), target)) {
            throw new GameRuleException("Invalid prompt target");
        }
        answers.put(promptId, target);
        if (answers.keySet().containsAll(prompts.keySet())) {
            session.resolution().completePromptLayer(resolveCurrentBatch());
        }
    }

    public void tick(long tick) {
        if (prompts.isEmpty()) return;
        if (prompts.values().stream().anyMatch(prompt -> prompt.deadlineTick() <= tick)) {
            for (PendingAbilityPrompt prompt : prompts.values()) answers.putIfAbsent(prompt.promptId(), new AbilityTarget.NoTarget());
            session.resolution().completePromptLayer(resolveCurrentBatch());
        }
    }

    public List<AbilityResolution> resolveCurrentBatch() {
        if (prompts.isEmpty()) return List.of();
        List<AbilityResolution> results = new ArrayList<>();
        for (PendingAbilityPrompt prompt : prompts.values()) {
            AbilityTarget target = answers.getOrDefault(prompt.promptId(), new AbilityTarget.NoTarget());
            results.add(session.executeTriggered(new AbilityIntent(prompt.player(), prompt.abilityInstance(), target), prompt.trigger()));
        }
        prompts.clear();
        answers.clear();
        return List.copyOf(results);
    }
}
