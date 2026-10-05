package net.methanium.veiled.config;

import java.util.Optional;

import net.methanium.veiled.config.role.RoleRuleSetting;

final class RoleRuleSettingDefinition implements GameSettingDefinition {
    private final RoleRuleSetting<?> setting;

    RoleRuleSettingDefinition(RoleRuleSetting<?> setting) {
        this.setting = setting;
    }
    @Override public String id() { return setting.id(); }
    @Override public GameSettingType type() { return setting.type(); }
    @Override public GameSettingSection section() { return GameSettingSection.ROLE; }
    @Override public Optional<String> ownerRoleId() { return Optional.of(setting.ownerRoleId()); }
    @Override public Object configuredValue(GameConfig config) {
        return configured(setting, config);
    }
    private static <T> T configured(RoleRuleSetting<T> setting, GameConfig config) {
        return setting.configuredValue(new net.methanium.veiled.config.role.RoleRuleConfig(config.roleRules().values()));
    }
    @Override public Object overrideValue(GameConfigOverrides overrides) {
        String raw = overrides == null ? null : overrides.roleRules().raw(id());
        return raw == null ? null : setting.parse(raw);
    }
    @Override public Object parse(String raw) { return setting.parse(raw); }
    @Override public String inputValue(Object value) { return formatValue(setting, value); }
    @Override public String format(Object value) { return formatValue(setting, value); }
    private static <T> String formatValue(RoleRuleSetting<T> setting, Object value) {
        return setting.format(setting.valueType().cast(value));
    }
    @Override public GameConfig set(GameConfig config, String raw) {
        setting.parse(raw);
        var builder = GameConfigBuilder.from(config);
        builder.setRoleRule(id(), raw);
        return builder.build();
    }
    @Override public GameConfigOverrides setOverride(GameConfigOverrides overrides, String raw) {
        setting.parse(raw);
        var builder = GameConfigOverridesBuilder.from(overrides);
        builder.setRoleRule(id(), raw);
        return builder.build();
    }
    @Override public GameConfigOverrides clearOverride(GameConfigOverrides overrides) {
        var builder = GameConfigOverridesBuilder.from(overrides);
        builder.setRoleRule(id(), null);
        return builder.build();
    }
}
