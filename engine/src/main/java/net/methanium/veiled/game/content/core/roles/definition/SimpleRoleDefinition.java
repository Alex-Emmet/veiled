package net.methanium.veiled.game.content.core.roles.definition;

import net.methanium.veiled.game.content.core.roles.setup.MummerRoleSetup;

import net.methanium.veiled.game.content.core.roles.policies.ForgetfulInterception;
import net.methanium.veiled.game.content.core.roles.policies.DoubterVote;
import net.methanium.veiled.game.content.core.roles.policies.FoolInterception;

import net.methanium.veiled.game.content.core.roles.policies.CorePotentialManRules;

import java.util.List;

import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleDefinitions;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.definition.RoleTextKeys;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.Team;

final class SimpleRoleDefinition {
    private SimpleRoleDefinition() {}

    static void register(String id, Team team, RoleArchetype archetype, String... abilities) {
        RoleRegistry.register(RoleDefinitions.unmodified(id, RoleTextKeys.veiled(id, "role.veiled." + id + ".timing"), team, archetype, List.of(abilities), RoleScores.UNSCORED));
    }
}
