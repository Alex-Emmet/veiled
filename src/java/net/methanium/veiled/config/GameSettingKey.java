package net.methanium.veiled.config;

import java.util.Arrays;

public enum GameSettingKey {
    MORNING_TICKS("morningTicks"), FREE_DAY_TICKS("freeDayTicks"),
    MEETING_POSITIONING_TICKS("meetingPositioningTicks"), MEETING_TICKS("meetingTicks"),
    POST_NOMINATION_MINIMUM_TICKS("postNominationMinimumTicks"), VOTER_TURN_MIN_TICKS("voterTurnMinTicks"),
    VOTER_TURN_MAX_TICKS("voterTurnMaxTicks"), RETURN_HOME_TICKS("returnHomeTicks"),
    NIGHT_MINIMUM_TICKS("nightMinimumTicks"), POSITION_GRACE_TICKS("positionGraceTicks"),
    POSITION_PULL_TICKS("positionPullTicks"), PULL_STRENGTH("pullStrength"),
    CONFIGURED_EXECUTION_SLOTS("configuredExecutionSlots"), DEAD_YES_VOTE_LIMIT("deadYesVoteLimit"),
    GAME_END_TICKS("gameEndTicks"), NOMINATION_DELAY_TICKS("nominationDelayTicks"),
    EXECUTION_POSITIONING_TICKS("executionPositioningTicks"), EXECUTION_INTERVAL_TICKS("executionIntervalTicks"),
    NIGHT_RESOLUTION_PROMPT_TICKS("nightResolutionPromptTicks"), EVENT_SPLASH_TICKS("eventSplashTicks");

    private final String id;
    GameSettingKey(String id) { this.id = id; }
    public String id() { return id; }
    public static GameSettingKey require(String id) {
        return Arrays.stream(values()).filter(key -> key.id.equals(id)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown game setting: " + id));
    }
}
