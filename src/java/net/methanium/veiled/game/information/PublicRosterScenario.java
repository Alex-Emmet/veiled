package net.methanium.veiled.game.information;

import java.util.Set;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.role.RosterCounts;

public record PublicRosterScenario(
        RosterCounts counts,
        Set<String> selectedModifierRoles,
        Set<String> rolesThatCanAppear) {
    public PublicRosterScenario {
        selectedModifierRoles = Set.copyOf(selectedModifierRoles);
        rolesThatCanAppear = Set.copyOf(rolesThatCanAppear);
    }

    public boolean canContainRole(GameSession session, String roleId) {
        return session.possibleRoleIds().contains(roleId) && rolesThatCanAppear.contains(roleId);
    }
}
