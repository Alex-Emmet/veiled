package net.methanium.veiled.client.screen;

import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.ability.TargetSpec;

record DiagramInteractionSnapshot(boolean active, boolean nomination, boolean pendingSubmission,
        TargetSpec targetSpec, Set<UUID> selectedPlayers, UUID rolePlayer, String presentationId) {
    static DiagramInteractionSnapshot inactive() {
        return new DiagramInteractionSnapshot(false, false, false, null, Set.of(), null, null);
    }
    boolean selected(UUID player) { return selectedPlayers.contains(player); }
}
