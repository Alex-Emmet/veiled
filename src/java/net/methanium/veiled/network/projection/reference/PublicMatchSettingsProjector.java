package net.methanium.veiled.network.projection.reference;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.network.view.reference.PublicMatchSettingsView;

public final class PublicMatchSettingsProjector {
    // Only global settings are public. Role-owned values use the existing public role rules.
    private static final List<GameSettingKey> PUBLIC_SETTINGS = Arrays.stream(GameSettingKey.values())
        .filter(GameSettingKey::globalSetting).toList();

    private PublicMatchSettingsProjector() {}
    public static PublicMatchSettingsView project(GameSession session) {
        return project(session.matchId().value(), session.config(), session.config());
    }

    public static PublicMatchSettingsView project(UUID scopeId, GameConfig config, GameConfig mapDefaults) {
        return new PublicMatchSettingsView(scopeId, PUBLIC_SETTINGS.stream()
            .map(key -> new PublicMatchSettingsView.Entry(key.id(), key.format(key.value(config)),
                key.inputValue(key.value(config)), key.inputValue(key.value(mapDefaults)))).toList());
    }
}
