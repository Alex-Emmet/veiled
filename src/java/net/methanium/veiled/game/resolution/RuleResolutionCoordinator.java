package net.methanium.veiled.game.resolution;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.prompt.PendingAbilityPrompt;

public final class RuleResolutionCoordinator {
    private final GameSession session;
    private final Deque<List<GameEvent>> eventBatches = new ArrayDeque<>();
    private final List<GameEvent> promptCandidates = new java.util.ArrayList<>();
    private boolean pumping;

    public RuleResolutionCoordinator(GameSession session) { this.session = session; }

    public void enqueueBatch(List<GameEvent> events) {
        if (!events.isEmpty()) eventBatches.addLast(List.copyOf(events));
    }

    public boolean blocked() { return session.prompts().hasPending(); }

    public boolean stable() {
        return !pumping && eventBatches.isEmpty() && promptCandidates.isEmpty() && !session.prompts().hasPending()
            && !session.execution().hasPending();
    }

    public void pump() {
        if (pumping || blocked()) return;
        pumping = true;
        try {
            while (!eventBatches.isEmpty()) {
                List<GameEvent> events = eventBatches.removeFirst();
                promptCandidates.addAll(events);
                apply(session.events().dispatchAutomatic(events));
                if (!eventBatches.isEmpty()) continue;
            }
            if (!promptCandidates.isEmpty()) {
                List<GameEvent> candidates = List.copyOf(promptCandidates);
                promptCandidates.clear();
                List<PendingAbilityPrompt> prompts = session.events().collectPrompts(candidates);
                if (!prompts.isEmpty()) {
                    session.prompts().openBatch(prompts);
                    session.views().publishAll();
                    return;
                }
            }
        } finally {
            pumping = false;
        }
        if (!blocked() && eventBatches.isEmpty() && promptCandidates.isEmpty() && session.execution().hasPending()) {
            enqueueBatch(session.execution().drainResolved());
            pump();
            return;
        }
        if (stable()) session.onResolutionStable();
    }

    public void completePromptLayer(List<AbilityResolution> prompted) {
        apply(prompted);
        pump();
    }

    public void apply(List<AbilityResolution> results) {
        var applied = session.effects().apply(results, DeathCause.ABILITY);
        enqueueBatch(applied.producedEvents());
    }
}
