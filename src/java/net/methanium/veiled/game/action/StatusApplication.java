package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.status.StatusDefinition;
import net.methanium.veiled.game.status.StatusLifetime;

public record StatusApplication(
    UUID source,
    UUID target,
    StatusDefinition status,
    int duration,
    StatusLifetime lifetime
) {
    public StatusApplication(UUID source, UUID target, StatusDefinition status, int duration) {
        this(source, target, status, duration, new StatusLifetime.DefinitionDefault());
    }
}
