package net.methanium.veiled.config.model;

import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.config.settings.GameSettingOverrideChange;

import java.util.List;

public final class GameConfigOverridesEditor {
    private GameConfigOverridesEditor() {}

    public static GameConfigOverrides apply(GameConfigOverrides base, List<GameSettingOverrideChange> changes) {
        var builder = GameConfigOverridesBuilder.from(base);
        for (var change : changes) {
            if (change instanceof GameSettingOverrideChange.Set set) set.key().setOverride(builder, set.raw());
            else if (change instanceof GameSettingOverrideChange.Clear clear) clear.key().clearOverride(builder);
        }
        return builder.build();
    }

    public static GameConfigOverrides set(GameConfigOverrides base, GameSettingKey key, String raw) {
        return apply(base, List.of(new GameSettingOverrideChange.Set(key, raw)));
    }

    public static GameConfigOverrides clear(GameConfigOverrides base, GameSettingKey key) {
        return apply(base, List.of(new GameSettingOverrideChange.Clear(key)));
    }
}
