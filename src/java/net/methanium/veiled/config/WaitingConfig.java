package net.methanium.veiled.config;

public record WaitingConfig(String mapId, String presetId, RolePoolConfig rolePool, GameConfig gameConfig) {
    public WaitingConfig(String mapId, String presetId, GameConfig gameConfig) {
        this(mapId, presetId, RolePoolConfig.allEnabled(), gameConfig);
    }

    public WaitingConfig {
        if (rolePool == null) rolePool = RolePoolConfig.allEnabled();
    }

    public WaitingConfig withMapId(String value) {
        return new WaitingConfig(value, presetId, rolePool, gameConfig);
    }

    public WaitingConfig withPresetId(String value) {
        return new WaitingConfig(mapId, value, rolePool, gameConfig);
    }

    public WaitingConfig withGameConfig(GameConfig value) {
        return new WaitingConfig(mapId, presetId, rolePool, value);
    }

    public WaitingConfig withRolePool(RolePoolConfig value) {
        return new WaitingConfig(mapId, presetId, value, gameConfig);
    }
}
