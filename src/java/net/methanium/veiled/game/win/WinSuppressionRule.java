package net.methanium.veiled.game.win;

import java.util.Set;
import net.methanium.veiled.game.role.RoleEffectDudPolicy;

public record WinSuppressionRule(String id, Set<String> suppressedRuleIds, WinRulePredicate predicate,
        RoleEffectDudPolicy dudPolicy) {
    public WinSuppressionRule(String id, Set<String> suppressedRuleIds, WinRulePredicate predicate) {
        this(id, suppressedRuleIds, predicate, RoleEffectDudPolicy.AFFECTED_BY_DUD);
    }

    public WinSuppressionRule {
        suppressedRuleIds = Set.copyOf(suppressedRuleIds);
    }
}
