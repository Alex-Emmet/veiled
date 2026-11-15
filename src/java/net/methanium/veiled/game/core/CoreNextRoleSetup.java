package net.methanium.veiled.game.core;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.GameRandom;
import net.methanium.veiled.game.MatchParameters;
import net.methanium.veiled.game.RandomDomain;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.setup.MatchSetupPlan;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRoster;

public final class CoreNextRoleSetup {
    private CoreNextRoleSetup() {}

    public static MatchSetupPlan planForRoster(RosterConfiguration configuration, MatchParameters parameters,
            ContentCatalog content, RoleRoster roster, long matchSeed) {
        if (!configuration.possibleRoleIds().contains("hitman")
                || !parameters.roleRules().get(CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST)) {
            return MatchSetupPlan.empty();
        }
        int length = parameters.roleRules().get(CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH);
        List<RoleDefinition> eligible = CoreNextRoleParameters.hitmanEligibleRoles(roster).stream()
            .sorted(java.util.Comparator.comparing(RoleDefinition::id)).toList();
        if (length < 1 || eligible.size() < length)
            throw new IllegalStateException("Roster cannot satisfy public Hitman contract");
        List<String> targets = new GameRandom(RandomDomain.PUBLIC_ROSTER_SETUP.seed(matchSeed))
            .shuffled(eligible).stream().limit(length).map(RoleDefinition::id).toList();
        return new MatchSetupPlan(targets);
    }

    public static void initializeMatchState(GameSession session, RoleRoster roster) {
        if (!session.possibleRoleIds().contains("hitman")) return;
        boolean publicContract = session.matchParameters().roleRules().get(CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST);
        int length = session.matchParameters().roleRules().get(CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH);
        if (publicContract) {
            List<String> targets = session.setupPlan().publicHitmanContractRoleIds();
            var eligible = CoreNextRoleParameters.hitmanEligibleRoles(roster).stream().map(RoleDefinition::id).toList();
            if (targets.size() != length || !eligible.containsAll(targets))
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
