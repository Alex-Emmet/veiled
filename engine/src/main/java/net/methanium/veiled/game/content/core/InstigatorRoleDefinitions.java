package net.methanium.veiled.game.content.core;

import net.methanium.veiled.game.content.core.rules.SpecialRoleWinDefinition;

import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.session.state.*;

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

final class InstigatorRoleDefinitions {
    private InstigatorRoleDefinitions() {}

    static void register() {
        CoreRoles.instigatorWithoutStandardFinalThree("hitman", new RoleScores(3, 2, -1),
            List.of(hitmanWin()), "hitman_kill", "hitman_progress");
        CoreRoles.instigator("hunter", new RoleScores(4, 3, -1), RosterModifiers.NONE, List.of(),
            List.of(hunterWin()), List.of(), hunterSetup(), "hunter_guess");
        CoreRoles.instigator("devourer", new RoleScores(2, 1, -1), RosterModifiers.NONE, List.of(),
            List.of(net.methanium.veiled.game.content.core.rules.SourceLifeWins.devourerWin()), List.of(), RoleSetupHooks.NONE, "devourer_devour");
        CoreRoles.instigator("scythe", new RoleScores(4, 1, -1), "scythe_anchor", "scythe_step");
        CoreRoles.instigator("plaguebearer", new RoleScores(3, 2, -1), RosterModifiers.NONE, List.of(),
            List.of(net.methanium.veiled.game.content.core.rules.SourceLifeWins.plagueWin()), List.of(), plagueSetup(),
            "plaguebearer_infect", "plaguebearer_spread");
    }

    private static RoleWinRule hitmanWin() {
        return SpecialRoleWinDefinition.win("hitman_contract_complete", "hitman", context -> context.session().memory()
            .get(CoreMemoryKeys.HITMAN_CONTRACT).map(contract -> contract.completedRoleIds()
                .containsAll(contract.targetRoleIds())).orElse(false), RoleEffectDudPolicy.AFFECTED_BY_DUD);
    }

    private static RoleWinRule hunterWin() {
        return SpecialRoleWinDefinition.win("hunter_trophies", "hunter", context -> context.session().memory()
            .getOrDefault(CoreMemoryKeys.HUNTER_TROPHIES, 0) >= context.session().matchParameters().roleRules().get(
            net.methanium.veiled.config.role.CoreRoleRuleSettings.HUNTER_TROPHY_THRESHOLD), RoleEffectDudPolicy.AFFECTED_BY_DUD);
    }

    private static RoleSetupHook hunterSetup() {
        return (session, player, role) -> {
            if (session.memory().get(CoreMemoryKeys.HUNTER_TROPHIES).isEmpty())
                session.memory().set(CoreMemoryKeys.HUNTER_TROPHIES, 0);
        };
    }

    private static RoleSetupHook plagueSetup() {
        return new RoleSetupHook() {
            @Override public void initialSetup(net.methanium.veiled.game.session.state.GameSession session,
                    net.methanium.veiled.game.participant.player.GamePlayer player,
                    net.methanium.veiled.game.content.role.definition.RoleInstance role) {
                role.memory().set(CoreMemoryKeys.PLAGUE_START_ROUND, 0);
            }
            @Override public void onTransformInto(net.methanium.veiled.game.session.state.GameSession session,
                    net.methanium.veiled.game.participant.player.GamePlayer player,
                    net.methanium.veiled.game.content.role.definition.RoleInstance role) {
                int start = PlagueSchedule.firstAvailableNightRound(session);
                role.memory().set(CoreMemoryKeys.PLAGUE_START_ROUND, start);
            }
        };
    }
}
