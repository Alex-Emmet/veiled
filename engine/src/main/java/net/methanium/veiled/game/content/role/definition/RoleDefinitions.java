package net.methanium.veiled.game.content.role.definition;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.List;

public final class RoleDefinitions {
    private RoleDefinitions() {}

    public static RoleDefinition unmodified(String id, RoleTextKeys text,
            Team team, RoleArchetype archetype, List<String> abilityIds, RoleScores scores) {
        return new RoleDefinition(id, text, team, archetype, abilityIds, RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), List.of(), scores, RoleSetupHooks.NONE,
            List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
