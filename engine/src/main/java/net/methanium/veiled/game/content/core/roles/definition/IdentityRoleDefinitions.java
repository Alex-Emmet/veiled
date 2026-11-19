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

public final class IdentityRoleDefinitions {
    private IdentityRoleDefinitions() {}

    public static void registerHostage() {
        SimpleRoleDefinition.register("hostage", Team.GOOD, RoleArchetype.BURDENER, "hostage_identity");
    }

    public static void registerOvereager() {
        RoleRegistry.register(RoleDefinitions.unmodified("overeager", RoleTextKeys.veiled("overeager", "role.veiled.overeager.timing"), Team.GOOD, RoleArchetype.BURDENER, List.of(), RoleScores.UNSCORED).withNominationModifiers(List.of(
                    net.methanium.veiled.game.content.role.definition.RoleModifierBinding.aliveOnly("overeager_nomination", context -> 1))));
    }

    public static void registerGoon() {
        SimpleRoleDefinition.register("goon", Team.NEUTRAL, RoleArchetype.NEUTRAL);
    }

    public static void registerGoonBurdener() {
        SimpleRoleDefinition.register("goon_burdener", Team.NEUTRAL, RoleArchetype.NEUTRAL);
    }

    public static void registerGoodTwin() {
        RoleRegistry.register(RoleDefinitions.unmodified("good_twin", RoleTextKeys.veiled("good_twin", "role.veiled.good_twin.timing"), Team.GOOD, RoleArchetype.VILLAGER, List.of("twin_pair", "good_twin_execution"), RoleScores.UNSCORED)
                .withSetupConstraints(net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.otherRole("a paired Evil Twin",
                    role -> role.id().equals("evil_twin"))));
    }

    public static void registerEvilTwin() {
        SimpleRoleDefinition.register("evil_twin", Team.BAD, RoleArchetype.ACCOMPLICE, "twin_pair");
    }

    public static void registerPotentialManAccomplice() {
        SimpleRoleDefinition.register("potential_man_accomplice", Team.BAD, RoleArchetype.ACCOMPLICE, "potential_man_attempt");
    }

    public static void registerPotentialManBurdener() {
        SimpleRoleDefinition.register("potential_man_burdener", Team.GOOD, RoleArchetype.BURDENER);
    }

    public static void registerPotentialManVillager() {
        RoleRegistry.register(new RoleDefinition("potential_man_villager", RoleTextKeys.veiled("potential_man_villager", "timing.veiled.each_night"),
                Team.GOOD, RoleArchetype.VILLAGER, List.of("potential_man_info"), RosterModifiers.NONE, List.of(),
                List.of(net.methanium.veiled.game.content.role.definition.RoleModifierBinding.aliveOnly("potential_redirect", CorePotentialManRules.redirect())),
                List.of(), List.of(), RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of()));
    }

    public static void registerMummer() {
        RoleRegistry.register(new RoleDefinition("mummer", RoleTextKeys.veiled("mummer", "timing.veiled.always"),
                Team.GOOD, RoleArchetype.BURDENER, List.of(), RosterModifiers.EXTRA_VILLAGER, List.of(), List.of(), List.of(), List.of(),
                RoleScores.UNSCORED, MummerRoleSetup.mummer(), List.of(), List.of())
                .withSetupConstraints(net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.apparentVillager()));
    }
}
