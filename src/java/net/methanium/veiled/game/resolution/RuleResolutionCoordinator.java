package net.methanium.veiled.game.resolution;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.event.TriggerDispatch;

public final class RuleResolutionCoordinator {
    private final GameSession session;
    private final Deque<List<GameEvent>> eventBatches = new ArrayDeque<>();
    private PendingTriggerLayer blockedLayer;
    private boolean pumping;

    public RuleResolutionCoordinator(GameSession session) { this.session = session; }

    public void enqueueBatch(List<GameEvent> events) {
        if (!events.isEmpty()) eventBatches.addLast(List.copyOf(events));
    }

    public boolean blocked() { return blockedLayer != null || session.prompts().hasPending(); }

    public boolean stable() {
        return !pumping && blockedLayer == null && eventBatches.isEmpty() && !session.prompts().hasPending();
    }

    public void pump() {
        if (pumping || blocked()) return;
        pumping = true;
        try {
            while (!eventBatches.isEmpty() && blockedLayer == null) {
                TriggerDispatch dispatch = session.events().dispatch(eventBatches.removeFirst());
                if (!dispatch.prompts().isEmpty()) {
                    blockedLayer = new PendingTriggerLayer(dispatch.automatic(), dispatch.prompts());
                    session.prompts().openBatch(dispatch.prompts());
                    session.synchronizeViewsPublic();
                    return;
                }
                apply(dispatch.automatic());
            }
        } finally {
            pumping = false;
        }
        if (stable()) session.onResolutionStable();
    }

    public void completePromptLayer(List<AbilityResolution> prompted) {
        if (blockedLayer == null) return;
        PendingTriggerLayer layer = blockedLayer;
        blockedLayer = null;
        List<AbilityResolution> combined = new ArrayList<>(layer.automatic());
        combined.addAll(prompted);
        apply(combined);
        pump();
    }

    public void apply(List<AbilityResolution> results) {
        var applied = session.effects().apply(results, net.methanium.veiled.game.DeathCause.ABILITY);
        enqueueBatch(applied.producedEvents());
    }
}
