package net.methanium.veiled.game.core;

import java.util.List;
import java.util.Set;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRoster;

public final class CoreNextRoleSetup {
    private CoreNextRoleSetup() {}

    public static void initializeMatchState(GameSession session, RoleRoster roster) {
        if (!session.possibleRoleIds().contains("hitman")) return;
        List<String> eligible = CoreNextRoleParameters.hitmanEligibleRoles(roster).stream()
            .map(RoleDefinition::id).toList();
        int length = session.matchParameters().roleRules().get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH);
        if (length < 1 || length > eligible.size()) throw new IllegalStateException("Invalid resolved Hitman contract length");
        var targets = session.random(net.methanium.veiled.game.RandomDomain.SETUP_INFORMATION)
            .shuffled(eligible).stream().limit(length).toList();
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT, new HitmanContract(targets, Set.of()));
    }
}
