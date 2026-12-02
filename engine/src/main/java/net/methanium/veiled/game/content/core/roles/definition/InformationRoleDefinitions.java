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

public final class InformationRoleDefinitions {
    private InformationRoleDefinitions() {}

    public static void registerAuditor() {
        SimpleRoleDefinition.register("auditor", Team.GOOD, RoleArchetype.VILLAGER, "auditor_info");
    }

    public static void registerApothecary() {
        SimpleRoleDefinition.register("apothecary", Team.GOOD, RoleArchetype.VILLAGER, "apothecary_info");
    }

    public static void registerInfiltrator() {
        SimpleRoleDefinition.register("infiltrator", Team.BAD, RoleArchetype.ACCOMPLICE, "infiltrator_info");
    }

    public static void registerSentinel() {
        SimpleRoleDefinition.register("sentinel", Team.GOOD, RoleArchetype.VILLAGER, "sentinel_info");
    }

    public static void registerCartographer() {
        SimpleRoleDefinition.register("cartographer", Team.GOOD, RoleArchetype.VILLAGER, "cartographer_info");
    }
}
