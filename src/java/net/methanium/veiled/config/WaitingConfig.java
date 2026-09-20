package net.methanium.veiled.config;

public final class WaitingConfig {
    private String mapId;
    private String presetId;
    private GameConfig gameConfig;

    public String mapId() {
        return mapId;
    }

    public void setMapId(String mapId) {
        this.mapId = mapId;
    }

    public String presetId() {
        return presetId;
    }

    public void setPresetId(String presetId) {
        this.presetId = presetId;
    }

    public GameConfig gameConfig() {
        return gameConfig;
    }

    public void setGameConfig(GameConfig gameConfig) {
        this.gameConfig = gameConfig;
    }
}