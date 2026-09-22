package net.methanium.veiled.config;

public record WaitingConfig(String mapId, String presetId, GameConfig gameConfig) {
    public WaitingConfig withMapId(String value) {
        return new WaitingConfig(value, presetId, gameConfig);
    }

    public WaitingConfig withPresetId(String value) {
        return new WaitingConfig(mapId, value, gameConfig);
    }

    public WaitingConfig withGameConfig(GameConfig value) {
        return new WaitingConfig(mapId, presetId, value);
    }
}
