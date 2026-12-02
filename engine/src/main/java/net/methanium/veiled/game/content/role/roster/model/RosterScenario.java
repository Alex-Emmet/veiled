package net.methanium.veiled.game.content.role.roster.model;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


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
