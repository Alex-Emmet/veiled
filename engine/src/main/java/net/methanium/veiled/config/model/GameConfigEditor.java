package net.methanium.veiled.config.model;

import net.methanium.veiled.config.settings.GameSettingKey;

public final class GameConfigEditor {
    private GameConfigEditor() {}

    public static GameConfig set(GameConfig base, GameSettingKey key, String raw) {
        return apply(base, java.util.Map.of(key, raw));
    }

    public static GameConfig apply(GameConfig base, java.util.Map<GameSettingKey, String> changes) {
        GameConfigBuilder builder = GameConfigBuilder.from(base);
        changes.forEach((key, raw) -> {
            key.parse(raw);
            key.set(builder, raw);
        });
        return builder.build();
    }
}
