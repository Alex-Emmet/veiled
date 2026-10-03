package net.methanium.veiled.game.role;

import net.methanium.veiled.game.ContentCatalog;

public record RoleSetupConstraintContext(RoleDefinition owner, RosterConfiguration configuration,
        RoleRoster roster, ContentCatalog content, RoleDefinition actualOwner) {
    public RoleSetupConstraintContext(RoleDefinition owner, RosterConfiguration configuration,
            RoleRoster roster, ContentCatalog content) {
        this(owner, configuration, roster, content, owner);
    }

    public RoleSetupConstraintContext forApparent(RoleDefinition apparent) {
        return new RoleSetupConstraintContext(apparent, configuration, roster, content, actualOwner);
    }
}
