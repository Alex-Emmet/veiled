package net.methanium.veiled.network.projection.reference;

import java.util.List;
import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.network.view.reference.PublicMatchSettingsView;

public final class PublicMatchSettingsProjector {
    // Only global settings are public. Role-owned values use the existing public role rules.
    private static final List<GameSettingKey> PUBLIC_SETTINGS = List.of(
        GameSettingKey.MORNING_TICKS, GameSettingKey.FREE_DAY_TICKS, GameSettingKey.MEETING_POSITIONING_TICKS,
        GameSettingKey.MEETING_TICKS, GameSettingKey.POST_NOMINATION_MINIMUM_TICKS,
        GameSettingKey.NOMINATION_RETURN_TO_SEATS_TICKS, GameSettingKey.VOTER_TURN_MIN_TICKS,
        GameSettingKey.VOTER_TURN_MAX_TICKS, GameSettingKey.VOTER_TURN_STEP_TICKS, GameSettingKey.RETURN_HOME_TICKS,
        GameSettingKey.NIGHT_MINIMUM_TICKS, GameSettingKey.POSITION_CORRECTION_GRACE_TICKS,
        GameSettingKey.CONFIGURED_EXECUTION_SLOTS, GameSettingKey.DEAD_YES_VOTE_LIMIT, GameSettingKey.GAME_END_TICKS,
        GameSettingKey.NOMINATION_DELAY_TICKS, GameSettingKey.EXECUTION_POSITIONING_TICKS,
        GameSettingKey.EXECUTION_INTERVAL_TICKS, GameSettingKey.TRIGGERED_PROMPT_TIMEOUT_TICKS,
        GameSettingKey.EVENT_SPLASH_TICKS, GameSettingKey.VOTING_POPUP_TICKS,
        GameSettingKey.MAX_NOMINATIONS_BY_PLAYER, GameSettingKey.MAX_NOMINATIONS_OF_PLAYER,
        GameSettingKey.MAX_EARLY_END_CALLS_BY_PLAYER, GameSettingKey.EARLY_END_VOTE_TICKS,
        GameSettingKey.DEFENDER_VOICE_GAIN, GameSettingKey.LOCATOR_BAR_MODE);

    private PublicMatchSettingsProjector() {}
    public static PublicMatchSettingsView project(GameSession session) {
        return project(session.matchId().value(), session.config());
    }

    public static PublicMatchSettingsView project(java.util.UUID scopeId, net.methanium.veiled.config.model.GameConfig config) {
        return new PublicMatchSettingsView(scopeId, PUBLIC_SETTINGS.stream()
            .map(key -> new PublicMatchSettingsView.Entry(key.id(), key.format(key.value(config)))).toList());
    }
}
