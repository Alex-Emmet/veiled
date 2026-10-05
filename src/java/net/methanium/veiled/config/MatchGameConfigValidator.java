package net.methanium.veiled.config;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;

import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.config.role.RoleRuleConfig;
import net.methanium.veiled.config.role.RoleRuleSetting;
import net.methanium.veiled.config.role.RoleRuleValidationContext;

import net.methanium.veiled.game.role.RosterConfiguration;

public final class MatchGameConfigValidator {
    private MatchGameConfigValidator() {}

    public static List<ConfigValidationIssue> issues(GameConfig config,
            RosterConfiguration roster, int playerCount) {
        List<ConfigValidationIssue> issues = new ArrayList<>();
        var context = new RoleRuleValidationContext(roster, playerCount);
        for (var setting : CoreRoleRuleSettings.all()) {
            issues.addAll(validate(setting, config, roster, context));
        }
        return List.copyOf(issues);
    }

    private static <T> List<ConfigValidationIssue> validate(RoleRuleSetting<T> setting,
            GameConfig config, RosterConfiguration roster, RoleRuleValidationContext context) {
        Object configured = GameSettingCatalog.require(setting.id()).configuredValue(config);
        var roleConfig = new RoleRuleConfig(Map.of(setting.id(), setting.format(setting.valueType().cast(configured))));
        return setting.validate(setting.resolve(roleConfig, roster), context);
    }
}
