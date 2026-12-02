package net.methanium.veiled.game.content.role.synergy;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import java.util.List;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.RoleRuleValues;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;

/** Rule values are absent when no valid effective map configuration is available. */
public record RoleSynergyContext(ContentCatalog content, RosterConfiguration configuration,
        RoleRuleValues roleRules) {
    public List<RoleDefinition> publicRolePool() {
        return configuration.possibleRoleIds().stream().map(content::role).toList();
    }
}
