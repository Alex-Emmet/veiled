package net.methanium.veiled.config.model;

public record WaitingConfig(String mapId, WaitingRosterConfig roster, GameConfigOverrides gameOverrides) {
    public WaitingConfig {
        if (roster == null) roster = WaitingRosterConfig.empty();
        if (gameOverrides == null) gameOverrides = GameConfigOverrides.none();
    }
    public WaitingConfig withMapId(String value) { return new WaitingConfig(value, roster, gameOverrides); }
    public WaitingConfig withRoster(WaitingRosterConfig value) { return new WaitingConfig(mapId, value, gameOverrides); }
    public WaitingConfig withGameOverrides(GameConfigOverrides value) { return new WaitingConfig(mapId, roster, value); }
}
