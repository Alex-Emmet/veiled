package net.methanium.veiled.config;

public sealed interface GameSettingOverrideChange {
    GameSettingKey key();
    record Set(GameSettingKey key, String raw) implements GameSettingOverrideChange {}
    record Clear(GameSettingKey key) implements GameSettingOverrideChange {}
}
