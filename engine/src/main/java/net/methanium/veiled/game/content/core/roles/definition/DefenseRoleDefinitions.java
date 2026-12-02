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

public final class DefenseRoleDefinitions {
    private DefenseRoleDefinitions() {}

    public static void registerDoubter() {
        RoleRegistry.register(new RoleDefinition("doubter", RoleTextKeys.veiled("doubter", "timing.veiled.passive"),
                Team.GOOD, RoleArchetype.BURDENER, List.of(), RosterModifiers.NONE,
                List.of(net.methanium.veiled.game.content.role.definition.RoleModifierBinding.persistsAfterDeath("doubter_vote", DoubterVote.doubterVote())),
                List.of(), List.of(), List.of(), RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of())
            .withConcepts(net.methanium.veiled.game.knowledge.presentation.RuleConcept.VOTE_COUNT_MODIFIER));
    }

    public static void registerFool() {
        RoleRegistry.register(new RoleDefinition("fool", RoleTextKeys.veiled("fool", "timing.veiled.passive"),
                Team.GOOD, RoleArchetype.VILLAGER, List.of(), RosterModifiers.NONE, List.of(),
                List.of(net.methanium.veiled.game.content.role.definition.RoleModifierBinding.aliveOnly("fool_save", FoolInterception.foolInterception())),
                List.of(), List.of(), RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of()));
    }

    public static void registerForgetful() {
        RoleRegistry.register(new RoleDefinition("forgetful", RoleTextKeys.veiled("forgetful", "timing.veiled.passive"),
                Team.GOOD, RoleArchetype.VILLAGER, List.of(), RosterModifiers.NONE, List.of(),
                List.of(net.methanium.veiled.game.content.role.definition.RoleModifierBinding.aliveOnly("forgetful_delay", ForgetfulInterception.forgetfulInterception())),
                List.of(), List.of(), RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of()));
    }
}
