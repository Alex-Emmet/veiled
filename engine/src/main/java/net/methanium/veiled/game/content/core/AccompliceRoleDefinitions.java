package net.methanium.veiled.game.content.core;

import net.methanium.veiled.game.content.core.rules.SpecialRoleWinDefinition;

import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.session.random.*;

import net.methanium.veiled.game.content.core.abilities.policy.PlagueSchedule;


import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.roles.state.DemagogueProgress;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.setup.RoleSetupHook;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy;
import net.methanium.veiled.game.mechanics.win.rules.RoleWinRule;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;
import net.methanium.veiled.game.mechanics.win.model.WinRecipient;

final class AccompliceRoleDefinitions {
    private AccompliceRoleDefinitions() {}

    static void register() {
        accomplice("martyr", new RoleScores(2, 4, -1), List.of("martyr_execution_qualify"), List.of(
            SpecialRoleWinDefinition.win("martyr_executed", "martyr", context -> context.owner().role().memory()
                .getOrDefault(CoreMemoryKeys.MARTYR_EXECUTION_QUALIFIED, false), RoleEffectDudPolicy.UNAFFECTED)), RoleSetupHooks.NONE);
        accomplice("demagogue", new RoleScores(2, 4, -1), List.of("demagogue_execution_qualify"), List.of(
            SpecialRoleWinDefinition.win("demagogue_executions", "demagogue", context -> context.owner().role().memory()
                .getOrDefault(CoreMemoryKeys.DEMAGOGUE_PROGRESS, DemagogueProgress.empty()).count()
                    >= context.session().matchParameters().roleRules().get(
                        net.methanium.veiled.config.role.CoreRoleRuleSettings.DEMAGOGUE_EXECUTION_THRESHOLD),
                RoleEffectDudPolicy.UNAFFECTED)), RoleSetupHooks.NONE);
        accomplice("provocateur", new RoleScores(3, 3, -1), List.of("provocateur_registration_report", "provocateur_copy_report"), List.of(), RoleSetupHooks.NONE);
        accomplice("prosecutor", new RoleScores(2, 4, -1), List.of("prosecutor_target", "prosecutor_bind_nomination"), List.of(), prosecutorSetup(),
            net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.otherRole(
                "another non-Evil starting player", role -> role.team() != Team.BAD));
        accomplice("turncoat", new RoleScores(3, 3, -1), List.of("turncoat_choose", "turncoat_arm",
            "turncoat_execution_qualify"), List.of(net.methanium.veiled.game.content.core.rules.SourceLifeWins.turncoatWin()), RoleSetupHooks.NONE);
        accomplice("heretic", new RoleScores(3, 3, -1), List.of("heretic_name_role"), List.of(), RoleSetupHooks.NONE);
    }

    private static RoleSetupHook prosecutorSetup() {
        return (session, player, role) -> {
            List<UUID> eligible = session.players().stream().filter(net.methanium.veiled.game.participant.player.GamePlayer::alive)
                .filter(candidate -> candidate.effectiveTeam() != Team.BAD)
                .map(net.methanium.veiled.game.participant.player.GamePlayer::id).toList();
            if (eligible.isEmpty()) throw new IllegalStateException("Prosecutor has no eligible target");
            session.memory().set(CoreMemoryKeys.PROSECUTOR_TARGET,
                session.random(net.methanium.veiled.game.session.random.RandomDomain.SETUP_INFORMATION).choose(eligible));
        };
    }

    private static void accomplice(String id, RoleScores scores, List<String> abilities, List<RoleWinRule> wins,
            RoleSetupHook setup) {
        RoleRegistry.register(new RoleDefinition(id, CoreRoles.text(id), Team.BAD, RoleArchetype.ACCOMPLICE,
            abilities, RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), scores,
            setup, wins, List.of()));
    }

    private static void accomplice(String id, RoleScores scores, List<String> abilities, List<RoleWinRule> wins,
            RoleSetupHook setup, net.methanium.veiled.game.content.role.setup.RoleSetupConstraint... constraints) {
        RoleRegistry.register(new RoleDefinition(id, CoreRoles.text(id), Team.BAD, RoleArchetype.ACCOMPLICE,
            abilities, RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), scores,
            setup, wins, List.of()).withSetupConstraints(constraints));
    }
}
