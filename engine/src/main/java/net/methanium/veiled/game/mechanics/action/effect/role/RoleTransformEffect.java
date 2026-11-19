package net.methanium.veiled.game.mechanics.action.effect.role;

import net.methanium.veiled.game.mechanics.death.model.*;

import java.util.UUID;

public record RoleTransformEffect(UUID source, UUID target, String newRoleId,
        net.methanium.veiled.game.history.role.HistoricalIdentity predecessor,
        net.methanium.veiled.game.mechanics.death.model.DeathRecord triggeringDeath,
        net.methanium.veiled.game.history.life.ExecutionRecord triggeringExecution) {
    public RoleTransformEffect(UUID source, UUID target, String newRoleId) {
        this(source, target, newRoleId, null, null, null);
    }
}
