package net.methanium.veiled.game.role;

import java.util.Set;

public record EffectiveRolePool(Set<String> roleIds) {
    public EffectiveRolePool {
        roleIds = Set.copyOf(roleIds);
    }

    public boolean contains(String roleId) {
        return roleIds.contains(roleId);
    }
}
