package net.methanium.veiled.game.content.setup;

import java.util.List;
import java.util.Set;

public record MatchSetupPlan(List<String> publicHitmanContractRoleIds) {
    public MatchSetupPlan {
        publicHitmanContractRoleIds = List.copyOf(publicHitmanContractRoleIds);
        if (publicHitmanContractRoleIds.size() != Set.copyOf(publicHitmanContractRoleIds).size()) {
            throw new IllegalArgumentException("Public Hitman contract must contain unique roles");
        }
    }

    public static MatchSetupPlan empty() { return new MatchSetupPlan(List.of()); }

    public boolean hasPublicHitmanContract() { return !publicHitmanContractRoleIds.isEmpty(); }
}
