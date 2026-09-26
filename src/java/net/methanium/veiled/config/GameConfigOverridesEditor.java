package net.methanium.veiled.config;

public final class GameConfigOverridesEditor {
    private GameConfigOverridesEditor() {}

    public static GameConfigOverrides set(GameConfigOverrides base, GameSettingKey key, String raw) {
        if (base == null) base = GameConfigOverrides.none();
        Object parsed = switch (key) {
            case PULL_STRENGTH -> Double.parseDouble(raw);
            case CONFIGURED_EXECUTION_SLOTS, DEAD_YES_VOTE_LIMIT -> Integer.parseInt(raw);
            default -> SettingParser.ticks(raw);
        };
        return update(base, key, parsed);
    }

    public static GameConfigOverrides clear(GameConfigOverrides base, GameSettingKey key) {
        return update(base == null ? GameConfigOverrides.none() : base, key, null);
    }

    private static GameConfigOverrides update(GameConfigOverrides b, GameSettingKey k, Object v) {
        return new GameConfigOverrides(
            k == GameSettingKey.MORNING_TICKS ? (Long) v : b.morningTicks(),
            k == GameSettingKey.FREE_DAY_TICKS ? (Long) v : b.freeDayTicks(),
            k == GameSettingKey.MEETING_POSITIONING_TICKS ? (Long) v : b.meetingPositioningTicks(),
            k == GameSettingKey.MEETING_TICKS ? (Long) v : b.meetingTicks(),
            k == GameSettingKey.POST_NOMINATION_MINIMUM_TICKS ? (Long) v : b.postNominationMinimumTicks(),
            k == GameSettingKey.VOTER_TURN_MIN_TICKS ? (Long) v : b.voterTurnMinTicks(),
            k == GameSettingKey.VOTER_TURN_MAX_TICKS ? (Long) v : b.voterTurnMaxTicks(),
            k == GameSettingKey.VOTER_TURN_STEP_TICKS ? (Long) v : b.voterTurnStepTicks(),
            k == GameSettingKey.RETURN_HOME_TICKS ? (Long) v : b.returnHomeTicks(),
            k == GameSettingKey.NIGHT_MINIMUM_TICKS ? (Long) v : b.nightMinimumTicks(),
            k == GameSettingKey.POSITION_CORRECTION_GRACE_TICKS ? (Long) v : b.positionCorrectionGraceTicks(),
            k == GameSettingKey.POSITION_PULL_TICKS ? (Long) v : b.positionPullTicks(),
            k == GameSettingKey.PULL_STRENGTH ? (Double) v : b.pullStrength(),
            k == GameSettingKey.CONFIGURED_EXECUTION_SLOTS ? (Integer) v : b.configuredExecutionSlots(),
            k == GameSettingKey.DEAD_YES_VOTE_LIMIT ? (Integer) v : b.deadYesVoteLimit(),
            k == GameSettingKey.GAME_END_TICKS ? (Long) v : b.gameEndTicks(),
            k == GameSettingKey.NOMINATION_DELAY_TICKS ? (Long) v : b.nominationDelayTicks(),
            k == GameSettingKey.EXECUTION_POSITIONING_TICKS ? (Long) v : b.executionPositioningTicks(),
            k == GameSettingKey.EXECUTION_INTERVAL_TICKS ? (Long) v : b.executionIntervalTicks(),
            k == GameSettingKey.TRIGGERED_PROMPT_TIMEOUT_TICKS ? (Long) v : b.triggeredPromptTimeoutTicks(),
            k == GameSettingKey.EVENT_SPLASH_TICKS ? (Long) v : b.eventSplashTicks(),
            k == GameSettingKey.VOTING_POPUP_TICKS ? (Long) v : b.votingPopupTicks(),
            k == GameSettingKey.ACTION_REJECTED_POPUP_TICKS ? (Long) v : b.actionRejectedPopupTicks());
    }
}
