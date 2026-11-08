package net.methanium.veiled.game.action;

import java.util.UUID;

public record PairedRoleTransformEffect(UUID source, UUID first, String expectedFirstRole,
        String firstRoleId, UUID second, String expectedSecondRole, String secondRoleId, String cause,
        int firstGeneration, int secondGeneration) {}
