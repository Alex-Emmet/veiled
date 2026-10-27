package net.methanium.veiled.game.core;

import java.util.List;
import java.util.Set;
import java.util.ArrayList;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.GameRandom;
import net.methanium.veiled.game.MatchParameters;
import net.methanium.veiled.game.RandomDomain;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterPlanner;
import net.methanium.veiled.game.setup.MatchSetupPlan;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRoster;

public final class CoreNextRoleSetup {
    private CoreNextRoleSetup() {}

    public static MatchSetupPlan planBeforeRoster(RosterConfiguration configuration, MatchParameters parameters,
            ContentCatalog content, int playerCount, long matchSeed) {
        return planBeforeRoster(configuration, parameters, content, playerCount, matchSeed, new RosterPlanner(content));
    }

    public static MatchSetupPlan planBeforeRoster(RosterConfiguration configuration, MatchParameters parameters,
            ContentCatalog content, int playerCount, long matchSeed, RosterPlanner planner) {
        if (!configuration.possibleRoleIds().contains("hitman")
                || !parameters.roleRules().get(CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST)) {
            return MatchSetupPlan.empty();
        }
        int length = parameters.roleRules().get(CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH);
        List<RoleDefinition> candidates = configuration.possibleRoleIds().stream().map(content::role)
            .filter(role -> role.archetype() == RoleArchetype.VILLAGER || role.archetype() == RoleArchetype.BURDENER)
            .toList();
        List<RoleDefinition> contract;
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.ROSTER_CONTRACT_SEARCH)) {
            contract = findPublicContract(configuration, planner, playerCount,
                new GameRandom(RandomDomain.PUBLIC_ROSTER_SETUP.seed(matchSeed)).shuffled(candidates), length, 0, new ArrayList<>());
        }
        if (contract == null) throw new IllegalStateException("No feasible public Hitman contract can be generated");
        return new MatchSetupPlan(contract.stream().map(RoleDefinition::id).toList());
    }

    private static List<RoleDefinition> findPublicContract(RosterConfiguration configuration, RosterPlanner planner,
            int playerCount, List<RoleDefinition> candidates, int length, int start, List<RoleDefinition> chosen) {
        if (planner.findWithForcedRoles(configuration, playerCount, chosen).isEmpty()) return null;
        if (chosen.size() == length) return List.copyOf(chosen);
        int stillNeeded = length - chosen.size();
        for (int index = start; index <= candidates.size() - stillNeeded; index++) {
            chosen.add(candidates.get(index));
            var result = findPublicContract(configuration, planner, playerCount, candidates, length, index + 1, chosen);
            if (result != null) return result;
            chosen.removeLast();
        }
        return null;
    }

    public static void initializeMatchState(GameSession session, RoleRoster roster) {
        if (!session.possibleRoleIds().contains("hitman")) return;
        boolean publicContract = session.matchParameters().roleRules().get(CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST);
        int length = session.matchParameters().roleRules().get(CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH);
        if (publicContract) {
            List<String> targets = session.setupPlan().publicHitmanContractRoleIds();
            if (targets.size() != length || targets.stream().anyMatch(target -> !roster.containsRole(target)))
                throw new IllegalStateException("Public Hitman contract does not match the roster");
            session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT, new HitmanContract(targets, Set.of()));
            return;
        }
        if (!roster.containsRole("hitman")) return;
        List<String> eligible = CoreNextRoleParameters.hitmanEligibleRoles(roster).stream()
            .map(RoleDefinition::id).toList();
        if (length < 1 || length > eligible.size()) throw new IllegalStateException("Invalid resolved Hitman contract length");
        var targets = session.random(net.methanium.veiled.game.RandomDomain.SETUP_INFORMATION)
            .shuffled(eligible).stream().limit(length).toList();
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT, new HitmanContract(targets, Set.of()));
    }
}
