package net.methanium.veiled.game.mechanics.action.effect.status;

import java.util.UUID;

import net.methanium.veiled.game.mechanics.status.StatusDefinition;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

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
