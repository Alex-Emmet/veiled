package net.methanium.veiled.config;

import java.util.Set;

public record RolePoolConfig(Set<String> disabledRoleIds) {
    public RolePoolConfig {
        disabledRoleIds = Set.copyOf(disabledRoleIds);
    }

    public boolean enabled(String roleId) {
        return !disabledRoleIds.contains(roleId);
    }

    public static RolePoolConfig allEnabled() {
        return new RolePoolConfig(Set.of());
    }
}
