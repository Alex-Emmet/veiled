package net.methanium.veiled.config.role;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;

import net.methanium.veiled.config.ConfigValidationIssue;
import net.methanium.veiled.config.GameSettingType;
import net.methanium.veiled.game.role.RosterConfiguration;

public final class RoleRuleSetting<T> {
    private final String id;
    private final String ownerRoleId;
    private final GameSettingType type;
    private final Class<T> valueType;
    private final T standardValue;
    private final Function<String, T> parser;
    private final Function<T, String> formatter;
    private final Function<T, List<ConfigValidationIssue>> configuredValidation;
    private final BiFunction<T, RosterConfiguration, T> resolver;
    private final RoleRuleFeasibility<T> feasibility;

    public RoleRuleSetting(String id, String ownerRoleId, GameSettingType type, Class<T> valueType,
            T standardValue, Function<String, T> parser, Function<T, String> formatter,
            Function<T, List<ConfigValidationIssue>> configuredValidation,
            BiFunction<T, RosterConfiguration, T> resolver, RoleRuleFeasibility<T> feasibility) {
        this.id = id;
        this.ownerRoleId = ownerRoleId;
        this.type = type;
        this.valueType = valueType;
        this.standardValue = standardValue;
        this.parser = parser;
        this.formatter = formatter;
        this.configuredValidation = configuredValidation;
        this.resolver = resolver;
        this.feasibility = feasibility;
    }

    public String id() { return id; }
    public String ownerRoleId() { return ownerRoleId; }
    public GameSettingType type() { return type; }
    public Class<T> valueType() { return valueType; }
    public T standardValue() { return standardValue; }
    public T parse(String raw) { return parser.apply(raw); }
    public String format(T value) { return formatter.apply(value); }
    public T configuredValue(RoleRuleConfig config) {
        String raw = config.raw(id);
        return raw == null ? standardValue : parse(raw);
    }
    public T resolve(RoleRuleConfig config, RosterConfiguration roster) {
        return resolveConfigured(configuredValue(config), roster);
    }
    public List<ConfigValidationIssue> validateConfigured(T value) { return configuredValidation.apply(value); }
    public T resolveConfigured(T value, RosterConfiguration roster) { return resolver.apply(value, roster); }
    public List<ConfigValidationIssue> validateResolved(T value, RoleRuleValidationContext context) {
        return feasibility.validate(value, context);
    }
    public List<ConfigValidationIssue> validate(T value, RoleRuleValidationContext context) {
        return feasibility.validate(value, context);
    }
}
