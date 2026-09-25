package net.methanium.veiled.game.role;

import java.util.List;

public record RosterPlan(List<RoleDefinition> selectedRoles, RosterCounts actualCounts) {
    public RosterPlan {
        selectedRoles = List.copyOf(selectedRoles);
    }

    public boolean contains(String roleId) {
        return selectedRoles.stream().anyMatch(role -> role.id().equals(roleId));
    }
}
