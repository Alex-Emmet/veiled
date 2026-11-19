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

public final class ControlRoleDefinitions {
    private ControlRoleDefinitions() {}

    public static void registerBallotThief() {
        SimpleRoleDefinition.register("ballot_thief", Team.BAD, RoleArchetype.ACCOMPLICE, "ballot_thief_choose");
    }

    public static void registerForger() {
        SimpleRoleDefinition.register("forger", Team.BAD, RoleArchetype.ACCOMPLICE, "forger_choose");
    }

    public static void registerCensor() {
        SimpleRoleDefinition.register("censor", Team.BAD, RoleArchetype.ACCOMPLICE, "censor_choose");
    }

    public static void registerIceWitch() {
        SimpleRoleDefinition.register("ice_witch", Team.BAD, RoleArchetype.ACCOMPLICE, "ice_witch_defer");
    }
}
