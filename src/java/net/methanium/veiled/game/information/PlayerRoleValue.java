package net.methanium.veiled.game.information;

import java.util.UUID;

public record PlayerRoleValue(UUID player, String roleId) {
    public PlayerRoleValue { roleId = net.methanium.veiled.game.role.RoleFamilies.publicRoleId(roleId); }
}
