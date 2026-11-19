package net.methanium.veiled.game.mechanics.meeting.board;

import java.util.UUID;

public record BoardPlacementEffect(UUID source, String sourceAbilityId, ActivationKind activation,
        boolean bypassOrdinaryThreshold, int requiredCountFloorOffset) {
    public enum ActivationKind { NOMINATION, BASE_YES }
}
