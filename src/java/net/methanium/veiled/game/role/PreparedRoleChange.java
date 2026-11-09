package net.methanium.veiled.game.role;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.ability.AbilityInstance;

public record PreparedRoleChange(UUID player, int expectedGeneration, RoleInstance role, List<AbilityInstance> abilities) {
    public PreparedRoleChange { abilities = List.copyOf(abilities); }
}
