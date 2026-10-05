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
            List.of(devourerWin()), List.of(), RoleSetupHooks.NONE, "devourer_devour", "devourer_release");
        CoreRoles.instigator("scythe", new RoleScores(4, 1, -1), "scythe_anchor", "scythe_step");
        CoreRoles.instigator("plaguebearer", new RoleScores(3, 2, -1), RosterModifiers.NONE, List.of(),
            List.of(plagueWin()), List.of(), plagueSetup(),
            "plaguebearer_infect", "plaguebearer_spread", "plaguebearer_cleanup");

        accomplice("martyr", new RoleScores(2, 4, -1), List.of(), List.of(win("martyr_executed", "martyr", context ->
            context.session().ledger().executions().stream().anyMatch(execution -> execution.died()
                && execution.player().equals(context.owner().id())
                && execution.round() >= context.session().matchParameters().roleRules().get(
                    net.methanium.veiled.config.role.CoreRoleRuleSettings.MARTYR_START_DAY)))), RoleSetupHooks.NONE);
        accomplice("demagogue", new RoleScores(2, 4, -1), List.of(), List.of(win("demagogue_executions", "demagogue", context -> {
            return context.session().ledger().executions().stream().filter(execution -> execution.died())
                .filter(execution -> execution.nominationId() != null)
                .filter(execution -> context.session().ledger().nomination(execution.nominationId())
                    .map(nomination -> nomination.nominator().equals(context.owner().id())).orElse(false))
                .map(net.methanium.veiled.game.history.ExecutionRecord::player).distinct().count()
                    >= context.session().matchParameters().roleRules().get(
                        net.methanium.veiled.config.role.CoreRoleRuleSettings.DEMAGOGUE_EXECUTION_THRESHOLD);
        })), RoleSetupHooks.NONE);
        accomplice("provocateur", new RoleScores(3, 3, -1), List.of("provocateur_registration_report", "provocateur_copy_report"), List.of(), RoleSetupHooks.NONE);
        accomplice("prosecutor", new RoleScores(2, 4, -1), List.of("prosecutor_target", "prosecutor_bind_nomination"), List.of(), prosecutorSetup(),
            net.methanium.veiled.game.role.RoleSetupConstraints.otherRole(
                "another non-Evil starting player", role -> role.team() != Team.BAD));
        accomplice("turncoat", new RoleScores(3, 3, -1), List.of("turncoat_choose", "turncoat_arm"), List.of(turncoatWin()), RoleSetupHooks.NONE);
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
        return win("plaguebearer_infection", "plaguebearer", context -> context.owner().alive()
            && context.session().players().stream().filter(net.methanium.veiled.game.player.GamePlayer::alive)
                .filter(player -> player.role().definition().team() != Team.BAD)
                .allMatch(player -> context.session().statuses()
                    .find(player, CoreStatuses.PLAGUE_INFECTED, context.owner().id()).isPresent()));
    }

    private static RoleWinRule turncoatWin() {
        return win("turncoat_execution", "turncoat", context -> {
            var memory = context.owner().role().memory();
            UUID target = memory.get(CoreMemoryKeys.TURNCOAT_TARGET).orElse(null);
            Long selectedAt = memory.get(CoreMemoryKeys.TURNCOAT_SELECTED_TICK).orElse(null);
            if (target == null || selectedAt == null || context.session().ledger().diedAfter(context.owner().id(), selectedAt))
                return false;
            return context.session().ledger().executions().stream().anyMatch(execution -> execution.died()
                && execution.player().equals(target) && execution.tick() > selectedAt);
        });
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
            if (!eligible.isEmpty()) session.memory().set(CoreMemoryKeys.PROSECUTOR_TARGET,
                session.random(net.methanium.veiled.game.RandomDomain.SETUP_INFORMATION).choose(eligible));
            UUID target = session.memory().get(CoreMemoryKeys.PROSECUTOR_TARGET).orElse(null);
            if (target != null) player.knowledge().add(new net.methanium.veiled.game.information.KnowledgeEntry(
                net.methanium.veiled.game.information.ObservationType.CUSTOM,
                net.methanium.veiled.game.information.InformationSubject.none(),
                net.methanium.veiled.game.information.InformationValue.player(target),
                "prosecutor_target", 0, net.methanium.veiled.game.MatchPhase.STARTING));
        };
    }
}
