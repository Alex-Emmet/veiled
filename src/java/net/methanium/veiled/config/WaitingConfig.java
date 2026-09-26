package net.methanium.veiled.config;

public record WaitingConfig(String mapId, String presetId, RolePoolConfig rolePool, GameConfigOverrides gameOverrides) {
    public WaitingConfig(String mapId, String presetId, GameConfigOverrides gameOverrides) {
        this(mapId, presetId, RolePoolConfig.allEnabled(), gameOverrides);
    }

    public WaitingConfig {
        if (rolePool == null) rolePool = RolePoolConfig.allEnabled();
        if (gameOverrides == null) gameOverrides = GameConfigOverrides.none();
    }

    public WaitingConfig withMapId(String value) {
        return new WaitingConfig(value, presetId, rolePool, gameOverrides);
    }

    public WaitingConfig withPresetId(String value) {
        return new WaitingConfig(mapId, value, rolePool, gameOverrides);
    }

    public WaitingConfig withGameOverrides(GameConfigOverrides value) {
        return new WaitingConfig(mapId, presetId, rolePool, value);
    }

    public WaitingConfig withRolePool(RolePoolConfig value) {
        return new WaitingConfig(mapId, presetId, value, gameOverrides);
    }
}
