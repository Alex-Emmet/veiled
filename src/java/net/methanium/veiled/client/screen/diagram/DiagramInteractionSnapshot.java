package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;

public record DiagramInteractionSnapshot(boolean active, boolean nomination, boolean pendingSubmission, boolean readOnly,
        TargetSpec targetSpec, Set<UUID> selectedPlayers, UUID rolePlayer, String presentationId,
        java.util.List<UUID> orderedPlayers, String abilityId, boolean draft) {
    DiagramInteractionSnapshot(boolean active, boolean nomination, boolean pendingSubmission, TargetSpec targetSpec,
            Set<UUID> selectedPlayers, UUID rolePlayer, String presentationId) {
        this(active, nomination, pendingSubmission, false, targetSpec, selectedPlayers, rolePlayer, presentationId,
            java.util.List.copyOf(selectedPlayers), null, false);
    }
    static DiagramInteractionSnapshot inactive() {
        return new DiagramInteractionSnapshot(false, false, false, null, Set.of(), null, null);
    }
    boolean selected(UUID player) { return selectedPlayers.contains(player); }
}
