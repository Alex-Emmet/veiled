package net.methanium.veiled.config;

public final class GameConfigEditor {
    private GameConfigEditor() {}

    public static GameConfig set(GameConfig base, GameSettingKey key, String raw) {
        GameConfigBuilder builder = GameConfigBuilder.from(base);
        key.set(builder, raw);
        return builder.build();
    }
}
