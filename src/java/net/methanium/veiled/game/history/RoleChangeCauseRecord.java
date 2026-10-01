package net.methanium.veiled.game.history;

import java.util.UUID;

public record RoleChangeCauseRecord(int round, long tick, UUID player, UUID source,
        UUID sourceAbilityInstance, String sourceAbilityId, String previousRole, String newRole) {}
