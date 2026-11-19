package net.methanium.veiled.game.content.role.roster.model;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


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