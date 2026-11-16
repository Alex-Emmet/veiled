package net.methanium.veiled.game.core;

import java.util.List;

import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleScores;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.RoleTextKeys;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.Team;

public final class CoreProposedRoles {
    public static final java.util.Set<String> ROLE_IDS = java.util.Set.of("auditor", "apothecary", "sentinel", "cartographer",
        "fool", "forgetful", "doubter", "overeager", "hostage", "forger", "censor", "ballot_thief", "infiltrator",
        "ice_witch", "headsman", "mimic", "reaper", "harbinger", "potential_man_villager", "potential_man_burdener",
        "potential_man_accomplice", "goon", "goon_burdener", "mummer", "good_twin", "evil_twin");
    private CoreProposedRoles() {}

    public static void initialize() {
        register("auditor", Team.GOOD, RoleArchetype.VILLAGER, "auditor_info");
        register("apothecary", Team.GOOD, RoleArchetype.VILLAGER, "apothecary_info");
        register("infiltrator", Team.BAD, RoleArchetype.ACCOMPLICE, "infiltrator_info");
        register("sentinel", Team.GOOD, RoleArchetype.VILLAGER, "sentinel_info");
        register("cartographer", Team.GOOD, RoleArchetype.VILLAGER, "cartographer_info");
        register("ballot_thief", Team.BAD, RoleArchetype.ACCOMPLICE, "ballot_thief_choose");
        register("forger", Team.BAD, RoleArchetype.ACCOMPLICE, "forger_choose");
        register("censor", Team.BAD, RoleArchetype.ACCOMPLICE, "censor_choose");
        register("ice_witch", Team.BAD, RoleArchetype.ACCOMPLICE, "ice_witch_defer");
        register("hostage", Team.GOOD, RoleArchetype.BURDENER, "hostage_identity");
        RoleRegistry.register(new RoleDefinition("overeager", RoleTextKeys.veiled("overeager", "role.veiled.overeager.timing"),
            Team.GOOD, RoleArchetype.BURDENER, List.of(), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(),
            RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of()).withNominationModifiers(List.of(
                net.methanium.veiled.game.role.RoleModifierBinding.aliveOnly("overeager_nomination", context -> 1))));
        register("goon", Team.NEUTRAL, RoleArchetype.NEUTRAL);
        register("goon_burdener", Team.NEUTRAL, RoleArchetype.NEUTRAL);
        RoleRegistry.register(new RoleDefinition("good_twin", RoleTextKeys.veiled("good_twin", "role.veiled.good_twin.timing"),
            Team.GOOD, RoleArchetype.VILLAGER, List.of("twin_pair", "good_twin_execution"), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of())
            .withSetupConstraints(net.methanium.veiled.game.role.RoleSetupConstraints.otherRole("a paired Evil Twin",
                role -> role.id().equals("evil_twin"))));
        register("evil_twin", Team.BAD, RoleArchetype.ACCOMPLICE, "twin_pair");
        register("potential_man_accomplice", Team.BAD, RoleArchetype.ACCOMPLICE, "potential_man_attempt");
        register("potential_man_burdener", Team.GOOD, RoleArchetype.BURDENER);
        RoleRegistry.register(new RoleDefinition("potential_man_villager", RoleTextKeys.veiled("potential_man_villager", "timing.veiled.each_night"),
            Team.GOOD, RoleArchetype.VILLAGER, List.of("potential_man_info"), RosterModifiers.NONE, List.of(),
            List.of(net.methanium.veiled.game.role.RoleModifierBinding.aliveOnly("potential_redirect", CorePotentialManRules.redirect())),
            List.of(), List.of(), RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of()));
        RoleRegistry.register(new RoleDefinition("mummer", RoleTextKeys.veiled("mummer", "timing.veiled.always"),
            Team.GOOD, RoleArchetype.BURDENER, List.of(), RosterModifiers.EXTRA_VILLAGER, List.of(), List.of(), List.of(), List.of(),
            RoleScores.UNSCORED, CoreProposedRoleSetup.mummer(), List.of(), List.of())
            .withSetupConstraints(net.methanium.veiled.game.role.RoleSetupConstraints.apparentVillager()));
        RoleRegistry.register(new RoleDefinition("doubter", RoleTextKeys.veiled("doubter", "timing.veiled.passive"),
            Team.GOOD, RoleArchetype.BURDENER, List.of(), RosterModifiers.NONE,
            List.of(net.methanium.veiled.game.role.RoleModifierBinding.persistsAfterDeath("doubter_vote", CoreProposedRoleRules.doubterVote())),
            List.of(), List.of(), List.of(), RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of()));
        RoleRegistry.register(new RoleDefinition("fool", RoleTextKeys.veiled("fool", "timing.veiled.passive"),
            Team.GOOD, RoleArchetype.VILLAGER, List.of(), RosterModifiers.NONE, List.of(),
            List.of(net.methanium.veiled.game.role.RoleModifierBinding.aliveOnly("fool_save", CoreProposedRoleRules.foolInterception())),
            List.of(), List.of(), RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of()));
        RoleRegistry.register(new RoleDefinition("forgetful", RoleTextKeys.veiled("forgetful", "timing.veiled.passive"),
            Team.GOOD, RoleArchetype.VILLAGER, List.of(), RosterModifiers.NONE, List.of(),
            List.of(net.methanium.veiled.game.role.RoleModifierBinding.aliveOnly("forgetful_delay", CoreProposedRoleRules.forgetfulInterception())),
            List.of(), List.of(), RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of()));
        CoreRoles.instigator("headsman", RoleScores.UNSCORED, "headsman_kill");
        CoreRoles.instigator("reaper", RoleScores.UNSCORED, "reaper_kill", "reaper_execution_attack");
        CoreRoles.instigator("mimic", RoleScores.UNSCORED, "mimic_kill", "mimic_disguise");
        CoreRoles.instigator("harbinger", RoleScores.UNSCORED, "harbinger_mark", "harbinger_kill");
    }

    private static void register(String id, Team team, RoleArchetype archetype, String... abilities) {
        RoleRegistry.register(new RoleDefinition(id, RoleTextKeys.veiled(id, "role.veiled." + id + ".timing"),
            team, archetype, List.of(abilities), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(),
            RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of()));
    }
}
