package net.methanium.veiled.config.validation;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.settings.GameSettingCatalog;

import java.util.List;
import java.util.ArrayList;

import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.config.role.RoleRuleSetting;
import net.methanium.veiled.config.role.RoleRuleValidationContext;

import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;

public final class MatchGameConfigValidator {
    private MatchGameConfigValidator() {}

    public static List<ConfigValidationIssue> issues(GameConfig config,
            RosterConfiguration roster, int playerCount) {
        List<ConfigValidationIssue> issues = new ArrayList<>();
        var context = new RoleRuleValidationContext(roster, playerCount);
        for (var setting : CoreRoleRuleSettings.all()) {
            issues.addAll(feasibilityIssues(setting, config, roster, context));
        }
        return List.copyOf(issues);
    }

    private static <T> List<ConfigValidationIssue> feasibilityIssues(RoleRuleSetting<T> setting,
            GameConfig config, RosterConfiguration roster, RoleRuleValidationContext context) {
        T configured = setting.valueType().cast(GameSettingCatalog.require(setting.id()).configuredValue(config));
        if (!setting.validateConfigured(configured).isEmpty()) return List.of();
        return setting.validateResolved(setting.resolveConfigured(configured, roster), context);
    }
}
