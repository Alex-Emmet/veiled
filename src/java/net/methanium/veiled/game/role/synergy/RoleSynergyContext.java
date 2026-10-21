package net.methanium.veiled.game.role.synergy;

import java.util.List;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.RoleRuleValues;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RosterConfiguration;

/** Rule values are absent when no valid effective map configuration is available. */
public record RoleSynergyContext(ContentCatalog content, RosterConfiguration configuration,
        RoleRuleValues roleRules) {
    public List<RoleDefinition> publicRolePool() {
        return configuration.possibleRoleIds().stream().map(content::role).toList();
    }
}
