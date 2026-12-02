package net.methanium.veiled.game.content.role.roster.model;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.List;

public record RosterPlan(List<RoleDefinition> selectedRoles, RosterCounts actualCounts) {
    public RosterPlan {
        selectedRoles = List.copyOf(selectedRoles);
    }

    public boolean contains(String roleId) {
        return selectedRoles.stream().anyMatch(role -> role.id().equals(roleId));
    }
}
