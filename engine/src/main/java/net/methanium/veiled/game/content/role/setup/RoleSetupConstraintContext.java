package net.methanium.veiled.game.content.role.setup;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import net.methanium.veiled.game.content.ContentCatalog;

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
