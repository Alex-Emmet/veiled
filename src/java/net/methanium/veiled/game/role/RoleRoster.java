package net.methanium.veiled.game.role;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record RoleRoster(
    Map<UUID, RoleDefinition> assignments,
    List<RoleDefinition> selectedRoles,
    RosterCounts actualCounts
) {
    public boolean containsRole(
        String roleId
    ) {
        return selectedRoles.stream()
            .anyMatch(role ->
                role.id().equals(roleId)
            );
    }
}