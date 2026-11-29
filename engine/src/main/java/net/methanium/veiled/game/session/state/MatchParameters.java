package net.methanium.veiled.game.session.state;

import java.util.LinkedHashMap;
import java.util.Map;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.config.role.RoleRuleConfig;
import net.methanium.veiled.config.role.RoleRuleSetting;
import net.methanium.veiled.game.content.core.roles.policies.GeneralRules;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;

public record MatchParameters(int generalDeadlineDay, RoleRuleValues roleRules,
        net.methanium.veiled.game.items.economy.EconomyConfig economy) {
    public MatchParameters(int generalDeadlineDay, RoleRuleValues roleRules) {
        this(generalDeadlineDay, roleRules, net.methanium.veiled.game.items.economy.EconomyConfig.defaults());
    }
    public MatchParameters {
        if (generalDeadlineDay <= 0) throw new IllegalArgumentException("General deadline day must be positive");
        if (economy != null) economy = economy.withDefaultDevices();
    }

    public static MatchParameters snapshot(GameConfig config, RosterConfiguration roster) {
        var values = resolveRoleRules(config, roster);
        int deadline = GeneralRules.deadline(config, roster);
        if (roster.possibleRoleIds().contains("hitman")
                && values.get(CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH) < 1)
            throw new IllegalArgumentException("Hitman contract length must resolve to at least one");
        if (roster.possibleRoleIds().contains("hunter")
                && values.get(CoreRoleRuleSettings.HUNTER_TROPHY_THRESHOLD) < 1)
            throw new IllegalArgumentException("Hunter Trophy threshold must be positive");
        if (roster.possibleRoleIds().contains("devourer")
                && values.get(CoreRoleRuleSettings.DEVOURER_WIN_THRESHOLD) < 1)
            throw new IllegalArgumentException("Devourer threshold must be positive");
        if (roster.possibleRoleIds().contains("martyr")
                && values.get(CoreRoleRuleSettings.MARTYR_START_DAY) < 1)
            throw new IllegalArgumentException("Martyr start day must be positive");
        if (roster.possibleRoleIds().contains("demagogue")
                && values.get(CoreRoleRuleSettings.DEMAGOGUE_EXECUTION_THRESHOLD) < 1)
            throw new IllegalArgumentException("Demagogue threshold must be positive");
        return new MatchParameters(Math.max(1, deadline), values, config.economy().withCurrentDefaultProducts());
    }

    public static RoleRuleValues resolveRoleRules(GameConfig config, RosterConfiguration roster) {
        Map<String, Object> resolved = new LinkedHashMap<>();
        for (RoleRuleSetting<?> setting : CoreRoleRuleSettings.all()) {
            resolveInto(setting, config, roster, resolved);
        }
        return new RoleRuleValues(resolved);
    }

    private static <T> void resolveInto(RoleRuleSetting<T> setting, GameConfig config,
            RosterConfiguration roster, Map<String, Object> values) {
        Object rawValue = GameSettingCatalog.require(setting.id()).configuredValue(config);
        var roleConfig = new RoleRuleConfig(Map.of(setting.id(), setting.format(setting.valueType().cast(rawValue))));
        values.put(setting.id(), setting.resolve(roleConfig, roster));
    }
}
