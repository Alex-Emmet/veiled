package net.methanium.veiled.game.win;

import java.util.Set;

public record WinSuppressionRule(String id, Set<String> suppressedRuleIds, WinRulePredicate predicate) {
    public WinSuppressionRule {
        suppressedRuleIds = Set.copyOf(suppressedRuleIds);
    }
}
