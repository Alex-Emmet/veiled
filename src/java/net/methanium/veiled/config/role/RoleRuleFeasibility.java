package net.methanium.veiled.config.role;

import java.util.List;

import net.methanium.veiled.config.ConfigValidationIssue;

@FunctionalInterface
public interface RoleRuleFeasibility<T> {
    List<ConfigValidationIssue> validate(T resolved, RoleRuleValidationContext context);
}
