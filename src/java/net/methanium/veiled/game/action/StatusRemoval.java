package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.status.StatusDefinition;

public record StatusRemoval(UUID source, UUID target, StatusDefinition status, Integer appliedRound) {
    public StatusRemoval(UUID source, UUID target, StatusDefinition status) {
        this(source, target, status, null);
    }
}
