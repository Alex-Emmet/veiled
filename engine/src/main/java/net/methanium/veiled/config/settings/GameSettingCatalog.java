package net.methanium.veiled.config.settings;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigEditor;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigOverridesEditor;
import net.methanium.veiled.config.validation.ConfigValidationException;
import net.methanium.veiled.config.validation.ConfigValidationIssue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Unified lookup for global and role-owned settings. */
public final class GameSettingCatalog {
    private static final List<GameSettingDefinition> ALL = java.util.stream.Stream.concat(
        Arrays.stream(GameSettingKey.values()).filter(GameSettingKey::globalSetting).map(Definition::new),
        net.methanium.veiled.config.role.CoreRoleRuleSettings.all().stream().map(RoleRuleSettingDefinition::new))
        .map(GameSettingDefinition.class::cast).toList();
    private static final Map<String, GameSettingDefinition> BY_ID = ALL.stream().collect(
        Collectors.toUnmodifiableMap(GameSettingDefinition::id, Function.identity()));

    private GameSettingCatalog() {}
    public static List<GameSettingDefinition> all() { return ALL; }
    public static GameSettingDefinition require(String id) {
        var definition = BY_ID.get(id);
        if (definition == null) throw new ConfigValidationException(List.of(new ConfigValidationIssue("unknown_setting", id, id)));
        return definition;
    }

    private record Definition(GameSettingKey key) implements GameSettingDefinition {
        @Override public String id() { return key.id(); }
        @Override public GameSettingType type() { return GameSettingType.valueOf(key.type().name()); }
        @Override public List<String> allowedValues() { return key.allowedValues(); }
        @Override public GameSettingSection section() { return key.section(); }
        @Override public Optional<String> ownerRoleId() { return key.ownerRoleId(); }
        @Override public Object configuredValue(GameConfig config) { return key.value(config); }
        @Override public Object overrideValue(GameConfigOverrides overrides) { return key.overrideValue(overrides); }
        @Override public Object parse(String raw) { return key.parse(raw); }
        @Override public String inputValue(Object value) { return key.inputValue(value); }
        @Override public String format(Object value) { return key.format(value); }
        @Override public GameConfig set(GameConfig config, String raw) { return GameConfigEditor.set(config, key, raw); }
        @Override public GameConfigOverrides setOverride(GameConfigOverrides overrides, String raw) {
            return GameConfigOverridesEditor.set(overrides, key, raw);
        }
        @Override public GameConfigOverrides clearOverride(GameConfigOverrides overrides) {
            return GameConfigOverridesEditor.clear(overrides, key);
        }
    }
}
