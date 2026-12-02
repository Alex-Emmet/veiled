package net.methanium.veiled.game.mechanics.action.effect.role;

import java.util.UUID;

public record PairedRoleTransformEffect(UUID source, UUID first, String expectedFirstRole,
        String firstRoleId, UUID second, String expectedSecondRole, String secondRoleId, String cause,
        int firstGeneration, int secondGeneration) {}
