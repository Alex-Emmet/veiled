package net.methanium.veiled.game.knowledge.information.value;

import java.util.UUID;

public record PlayerRoleValue(UUID player, String roleId) {
    public PlayerRoleValue { roleId = net.methanium.veiled.game.content.role.definition.RoleFamilies.publicRoleId(roleId); }
}
