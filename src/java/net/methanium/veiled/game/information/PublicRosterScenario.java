package net.methanium.veiled.game.information;

import java.util.Map;
import java.util.Set;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RosterCounts;

public record PublicRosterScenario(
        RosterCounts counts,
        Set<String> selectedModifierRoles,
        Map<RoleArchetype, Integer> modifierCounts) {
    public boolean canContainRole(GameSession session, String roleId) {
        if (!session.publicPreset().possibleRoleIds().contains(roleId)) return false;
        RoleDefinition role = RoleRegistry.get(roleId);
        if (role.rosterModifier().changesRoster()) return selectedModifierRoles.contains(roleId);
        int occupied = modifierCounts.getOrDefault(role.archetype(), 0);
        return counts.get(role.archetype()) > occupied;
    }
}
