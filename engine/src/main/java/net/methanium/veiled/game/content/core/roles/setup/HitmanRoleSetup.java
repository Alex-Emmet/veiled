package net.methanium.veiled.game.content.core.roles.setup;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.abilities.policy.HitmanEligibleRoles;


import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.roles.state.HitmanContract;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.session.state.MatchParameters;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.setup.MatchSetupPlan;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;

public final class HitmanRoleSetup {
    private HitmanRoleSetup() {}

    public static MatchSetupPlan planForRoster(RosterConfiguration configuration, MatchParameters parameters,
            ContentCatalog content, RoleRoster roster, long matchSeed) {
        if (!configuration.possibleRoleIds().contains("hitman")
                || !parameters.roleRules().get(CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST)) {
            return MatchSetupPlan.empty();
        }
        int length = parameters.roleRules().get(CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH);
        List<RoleDefinition> eligible = HitmanEligibleRoles.hitmanEligibleRoles(roster).stream()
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
            var eligible = HitmanEligibleRoles.hitmanEligibleRoles(roster).stream().map(RoleDefinition::id).toList();
            if (targets.size() != length || !eligible.containsAll(targets))
                throw new IllegalStateException("Public Hitman contract does not match the roster");
            session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT, new HitmanContract(targets, Set.of()));
            return;
        }
        if (!roster.containsRole("hitman")) return;
        List<String> eligible = HitmanEligibleRoles.hitmanEligibleRoles(roster).stream()
            .map(RoleDefinition::id).toList();
        if (length < 1 || length > eligible.size()) throw new IllegalStateException("Invalid resolved Hitman contract length");
        var targets = session.random(net.methanium.veiled.game.session.random.RandomDomain.SETUP_INFORMATION)
            .shuffled(eligible).stream().limit(length).toList();
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT, new HitmanContract(targets, Set.of()));
    }
}
