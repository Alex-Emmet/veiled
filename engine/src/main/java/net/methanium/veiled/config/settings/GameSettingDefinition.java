package net.methanium.veiled.config.settings;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigOverrides;

import java.util.Optional;

public interface GameSettingDefinition {
    String id();
    GameSettingType type();
    default java.util.List<String> allowedValues() { return java.util.List.of(); }
    GameSettingSection section();
    Optional<String> ownerRoleId();
    Object configuredValue(GameConfig config);
    Object overrideValue(GameConfigOverrides overrides);
    Object parse(String raw);
    String inputValue(Object value);
    String format(Object value);
    default boolean isAutomaticValue(Object value) { return false; }
    GameConfig set(GameConfig config, String raw);
    GameConfigOverrides setOverride(GameConfigOverrides overrides, String raw);
    GameConfigOverrides clearOverride(GameConfigOverrides overrides);
}
