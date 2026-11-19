package net.methanium.veiled.game.session.state;

import java.util.Map;

import net.methanium.veiled.config.role.RoleRuleSetting;

public record RoleRuleValues(Map<String, Object> values) {
    public RoleRuleValues { values = Map.copyOf(values); }
    public <T> T get(RoleRuleSetting<T> setting) {
        return setting.valueType().cast(values.get(setting.id()));
    }
}
