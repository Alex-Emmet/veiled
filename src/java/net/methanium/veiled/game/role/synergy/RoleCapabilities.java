package net.methanium.veiled.game.role.synergy;

import java.util.Set;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.RoleRuleValues;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;

public final class RoleCapabilities {
    private RoleCapabilities() {}

    // Attack effects producing DEMON_NIGHT_KILL, including conditional and scheduled attacks.
    public static final Set<String> INSTIGATOR_NIGHT_KILL = Set.of(
        "imp", "hydra", "shabaloth", "po", "greater_imp", "fang_gu", "hitman", "hunter", "scythe", "adder");

    public static boolean canProduceInstigatorNightKill(String roleId) {
        return INSTIGATOR_NIGHT_KILL.contains(roleId);
    }

    public static boolean hasSuppressibleNightAction(RoleDefinition role, ContentCatalog content,
            RoleRuleValues rules) {
        if (role.archetype() != RoleArchetype.INSTIGATOR) return false;
        if (role.id().equals("plaguebearer") && rules.get(CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL) == 0)
            return false;
        return role.abilityIds().stream().map(content::ability)
            .anyMatch(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT);
    }
}
