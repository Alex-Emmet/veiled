package net.methanium.veiled.game.role;

import java.util.Set;

public record RosterScenario(
        RosterCounts actualCounts,
        Set<String> selectedModifierRoleIds,
        Set<String> rolesThatCanAppear) {
    public RosterScenario {
        selectedModifierRoleIds = Set.copyOf(selectedModifierRoleIds);
        rolesThatCanAppear = Set.copyOf(rolesThatCanAppear);
    }

    public boolean canContain(String roleId) {
        return rolesThatCanAppear.contains(roleId);
    }
}
