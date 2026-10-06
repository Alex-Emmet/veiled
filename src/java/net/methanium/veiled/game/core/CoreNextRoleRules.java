package net.methanium.veiled.game.core;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleScores;
import net.methanium.veiled.game.role.RoleSetupHook;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.role.RoleEffectDudPolicy;
import net.methanium.veiled.game.win.RoleWinRule;
import net.methanium.veiled.game.win.WinPriority;
import net.methanium.veiled.game.win.WinRecipient;

public final class CoreNextRoleRules {
    private CoreNextRoleRules() {}

    public static void initialize() {
        CoreRoles.instigator("hitman", new RoleScores(3, 2, -1), RosterModifiers.NONE, List.of(),
            List.of(hitmanWin()), List.of(), RoleSetupHooks.NONE, "hitman_kill", "hitman_progress");
        CoreRoles.instigator("hunter", new RoleScores(4, 3, -1), RosterModifiers.NONE, List.of(),
            List.of(hunterWin()), List.of(), hunterSetup(), "hunter_guess");
        CoreRoles.instigator("devourer", new RoleScores(2, 1, -1), RosterModifiers.NONE, List.of(),
            List.of(devourerWin()), List.of(), RoleSetupHooks.NONE, "devourer_devour");
        CoreRoles.instigator("scythe", new RoleScores(4, 1, -1), "scythe_anchor", "scythe_step");
        CoreRoles.instigator("plaguebearer", new RoleScores(3, 2, -1), RosterModifiers.NONE, List.of(),
            List.of(plagueWin()), List.of(), plagueSetup(),
            "plaguebearer_infect", "plaguebearer_spread");

        accomplice("martyr", new RoleScores(2, 4, -1), List.of("martyr_execution_qualify"), List.of(
            qualifiedWin("martyr_executed", "martyr", context -> context.owner().role().memory()
                .getOrDefault(CoreMemoryKeys.MARTYR_EXECUTION_QUALIFIED, false))), RoleSetupHooks.NONE);
        accomplice("demagogue", new RoleScores(2, 4, -1), List.of("demagogue_execution_qualify"), List.of(
            qualifiedWin("demagogue_executions", "demagogue", context -> context.owner().role().memory()
                .getOrDefault(CoreMemoryKeys.DEMAGOGUE_PROGRESS, DemagogueProgress.empty()).count()
                    >= context.session().matchParameters().roleRules().get(
                        net.methanium.veiled.config.role.CoreRoleRuleSettings.DEMAGOGUE_EXECUTION_THRESHOLD))), RoleSetupHooks.NONE);
        accomplice("provocateur", new RoleScores(3, 3, -1), List.of("provocateur_registration_report", "provocateur_copy_report"), List.of(), RoleSetupHooks.NONE);
        accomplice("prosecutor", new RoleScores(2, 4, -1), List.of("prosecutor_target", "prosecutor_bind_nomination"), List.of(), prosecutorSetup(),
            net.methanium.veiled.game.role.RoleSetupConstraints.otherRole(
                "another non-Evil starting player", role -> role.team() != Team.BAD));
        accomplice("turncoat", new RoleScores(3, 3, -1), List.of("turncoat_choose", "turncoat_arm",
            "turncoat_execution_qualify"), List.of(turncoatWin()), RoleSetupHooks.NONE);
        accomplice("heretic", new RoleScores(3, 3, -1), List.of("heretic_name_role"), List.of(), RoleSetupHooks.NONE);
    }

    private static RoleWinRule hitmanWin() {
        return win("hitman_contract_complete", "hitman", context -> context.session().memory()
            .get(CoreMemoryKeys.HITMAN_CONTRACT).map(contract -> contract.completedRoleIds()
                .containsAll(contract.targetRoleIds())).orElse(false));
    }

    private static RoleWinRule hunterWin() {
        return win("hunter_trophies", "hunter", context -> context.session().memory()
            .getOrDefault(CoreMemoryKeys.HUNTER_TROPHIES, 0) >= context.session().matchParameters().roleRules().get(
                net.methanium.veiled.config.role.CoreRoleRuleSettings.HUNTER_TROPHY_THRESHOLD));
    }

    private static RoleWinRule devourerWin() {
        return win("devourer_threshold", "devourer", context -> context.owner().alive()
            && CoreNextRoleParameters.livingDevouredBy(context.session(), context.owner())
                >= context.session().matchParameters().roleRules().get(
                    net.methanium.veiled.config.role.CoreRoleRuleSettings.DEVOURER_WIN_THRESHOLD));
    }

    private static RoleWinRule plagueWin() {
        return win("plaguebearer_infection", "plaguebearer", context -> {
            if (!context.owner().alive()) return false;
            var livingNonEvil = context.session().players().stream()
                .filter(net.methanium.veiled.game.player.GamePlayer::alive)
                .filter(player -> player.role().definition().team() != Team.BAD).toList();
            return !livingNonEvil.isEmpty() && livingNonEvil.stream().allMatch(player ->
                context.session().statuses().find(player, CoreStatuses.PLAGUE_INFECTED,
                    context.owner().id()).isPresent());
        });
    }

    private static RoleWinRule turncoatWin() {
        return qualifiedWin("turncoat_execution", "turncoat", context -> context.owner().role().memory()
            .getOrDefault(CoreMemoryKeys.TURNCOAT_EXECUTION_QUALIFIED, false));
    }

    private static RoleWinRule qualifiedWin(String ruleId, String roleId,
            net.methanium.veiled.game.win.WinRulePredicate predicate) {
        return new RoleWinRule(ruleId, "win.veiled." + roleId + "." + ruleId,
            WinPriority.ROLE_OVERRIDE, WinRecipient.BAD, predicate, RoleEffectDudPolicy.UNAFFECTED);
    }

    private static RoleWinRule win(String ruleId, String roleId,
            net.methanium.veiled.game.win.WinRulePredicate predicate) {
        return new RoleWinRule(ruleId, "win.veiled." + roleId + "." + ruleId,
            WinPriority.ROLE_OVERRIDE, WinRecipient.BAD, predicate);
    }

    private static void accomplice(String id, RoleScores scores, List<String> abilities, List<RoleWinRule> wins,
            RoleSetupHook setup) {
        RoleRegistry.register(new RoleDefinition(id, CoreRoles.text(id), Team.BAD, RoleArchetype.ACCOMPLICE,
            abilities, RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), scores,
            setup, wins, List.of()));
    }

    private static void accomplice(String id, RoleScores scores, List<String> abilities, List<RoleWinRule> wins,
            RoleSetupHook setup, net.methanium.veiled.game.role.RoleSetupConstraint... constraints) {
        RoleRegistry.register(new RoleDefinition(id, CoreRoles.text(id), Team.BAD, RoleArchetype.ACCOMPLICE,
            abilities, RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), scores,
            setup, wins, List.of()).withSetupConstraints(constraints));
    }

    private static RoleSetupHook hunterSetup() {
        return (session, player, role) -> {
            if (session.memory().get(CoreMemoryKeys.HUNTER_TROPHIES).isEmpty())
                session.memory().set(CoreMemoryKeys.HUNTER_TROPHIES, 0);
        };
    }

    private static RoleSetupHook plagueSetup() {
        return new RoleSetupHook() {
            @Override public void initialSetup(net.methanium.veiled.game.GameSession session,
                    net.methanium.veiled.game.player.GamePlayer player,
                    net.methanium.veiled.game.role.RoleInstance role) {
                role.memory().set(CoreMemoryKeys.PLAGUE_START_ROUND, 0);
            }
            @Override public void onTransformInto(net.methanium.veiled.game.GameSession session,
                    net.methanium.veiled.game.player.GamePlayer player,
                    net.methanium.veiled.game.role.RoleInstance role) {
                int start = CoreNextRoleParameters.firstAvailableNightRound(session);
                role.memory().set(CoreMemoryKeys.PLAGUE_START_ROUND, start);
            }
        };
    }

    private static RoleSetupHook prosecutorSetup() {
        return (session, player, role) -> {
            List<UUID> eligible = session.players().stream().filter(net.methanium.veiled.game.player.GamePlayer::alive)
                .filter(candidate -> candidate.role().definition().team() != Team.BAD)
                .map(net.methanium.veiled.game.player.GamePlayer::id).toList();
            if (eligible.isEmpty()) throw new IllegalStateException("Prosecutor has no eligible target");
            session.memory().set(CoreMemoryKeys.PROSECUTOR_TARGET,
                session.random(net.methanium.veiled.game.RandomDomain.SETUP_INFORMATION).choose(eligible));
        };
    }
}
