package net.methanium.veiled.game.content.role.synergy;

import java.util.Set;

/** Another selected role must supply the mechanic or eligible target. */
public record RoleSynergyRule(String affectedRoleId, String mechanicId, RoleSynergyKind kind,
        Set<String> producerRoleIds) {
    public RoleSynergyRule { producerRoleIds = Set.copyOf(producerRoleIds); }
}
