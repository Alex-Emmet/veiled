package net.methanium.veiled.game.content.role.transition;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;

public record PreparedRoleChange(UUID player, int expectedGeneration, RoleInstance role, List<AbilityInstance> abilities) {
    public PreparedRoleChange {
        java.util.Objects.requireNonNull(role);
        abilities = List.copyOf(abilities);
        Math.incrementExact(expectedGeneration);
    }
}
