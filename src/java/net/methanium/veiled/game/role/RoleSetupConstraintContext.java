package net.methanium.veiled.game.role;

import net.methanium.veiled.game.ContentCatalog;

public record RoleSetupConstraintContext(RoleDefinition owner, RosterConfiguration configuration,
        RoleRoster roster, ContentCatalog content, long reservedVillagerClaims, RoleDefinition actualOwner) {
    public RoleSetupConstraintContext(RoleDefinition owner, RosterConfiguration configuration,
            RoleRoster roster, ContentCatalog content, long reservedVillagerClaims) {
        this(owner, configuration, roster, content, reservedVillagerClaims, owner);
    }

    public RoleSetupConstraintContext forApparent(RoleDefinition apparent) {
        return new RoleSetupConstraintContext(apparent, configuration, roster, content, reservedVillagerClaims, actualOwner);
    }
}
