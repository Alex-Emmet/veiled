package net.methanium.veiled.game.mechanics.win.rules;

import java.util.Set;
import java.util.UUID;

public record WinBlocker(String id, UUID owner, String actualRoleId, String functionalRoleId,
        Set<String> suppressedRuleIds, boolean allGoodClaims,
        net.methanium.veiled.game.history.role.HistoricalIdentity ownerIdentity) {
    public WinBlocker(String id, UUID owner, String actualRoleId, String functionalRoleId,
            Set<String> suppressedRuleIds, boolean allGoodClaims) {
        this(id, owner, actualRoleId, functionalRoleId, suppressedRuleIds, allGoodClaims, null);
    }
    public WinBlocker { suppressedRuleIds = Set.copyOf(suppressedRuleIds); }
}
