package net.methanium.veiled.game.action;

import java.util.UUID;

public record RoleTransformEffect(UUID source, UUID target, String newRoleId,
        net.methanium.veiled.game.history.HistoricalIdentity predecessor,
        net.methanium.veiled.game.death.DeathRecord triggeringDeath,
        net.methanium.veiled.game.history.ExecutionRecord triggeringExecution) {
    public RoleTransformEffect(UUID source, UUID target, String newRoleId) {
        this(source, target, newRoleId, null, null, null);
    }
}
