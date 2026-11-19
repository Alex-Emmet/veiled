package net.methanium.veiled.config.settings;

public sealed interface GameSettingOverrideChange {
    GameSettingKey key();
    record Set(GameSettingKey key, String raw) implements GameSettingOverrideChange {}
    record Clear(GameSettingKey key) implements GameSettingOverrideChange {}
}
