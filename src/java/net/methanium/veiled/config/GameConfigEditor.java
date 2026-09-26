package net.methanium.veiled.config;

public final class GameConfigEditor {
    private GameConfigEditor() {}

    public static GameConfig set(GameConfig base, GameSettingKey key, String raw) {
        long morning = base.morningTicks(), freeDay = base.freeDayTicks(), meetingPositioning = base.meetingPositioningTicks();
        long meeting = base.meetingTicks(), postNomination = base.postNominationMinimumTicks();
        long voterMin = base.voterTurnMinTicks(), voterMax = base.voterTurnMaxTicks(), returnHome = base.returnHomeTicks();
        long night = base.nightMinimumTicks(), grace = base.positionGraceTicks(), pullTicks = base.positionPullTicks();
        double strength = base.pullStrength();
        int slots = base.configuredExecutionSlots(), deadLimit = base.deadYesVoteLimit();
        long gameEnd = base.gameEndTicks(), nomination = base.nominationDelayTicks();
        long executionPositioning = base.executionPositioningTicks(), executionInterval = base.executionIntervalTicks();
        long prompt = base.nightResolutionPromptTicks(), splash = base.eventSplashTicks();
        switch (key) {
            case MORNING_TICKS -> morning = Long.parseLong(raw);
            case FREE_DAY_TICKS -> freeDay = Long.parseLong(raw);
            case MEETING_POSITIONING_TICKS -> meetingPositioning = Long.parseLong(raw);
            case MEETING_TICKS -> meeting = Long.parseLong(raw);
            case POST_NOMINATION_MINIMUM_TICKS -> postNomination = Long.parseLong(raw);
            case VOTER_TURN_MIN_TICKS -> voterMin = Long.parseLong(raw);
            case VOTER_TURN_MAX_TICKS -> voterMax = Long.parseLong(raw);
            case RETURN_HOME_TICKS -> returnHome = Long.parseLong(raw);
            case NIGHT_MINIMUM_TICKS -> night = Long.parseLong(raw);
            case POSITION_GRACE_TICKS -> grace = Long.parseLong(raw);
            case POSITION_PULL_TICKS -> pullTicks = Long.parseLong(raw);
            case PULL_STRENGTH -> strength = Double.parseDouble(raw);
            case CONFIGURED_EXECUTION_SLOTS -> slots = Integer.parseInt(raw);
            case DEAD_YES_VOTE_LIMIT -> deadLimit = Integer.parseInt(raw);
            case GAME_END_TICKS -> gameEnd = Long.parseLong(raw);
            case NOMINATION_DELAY_TICKS -> nomination = Long.parseLong(raw);
            case EXECUTION_POSITIONING_TICKS -> executionPositioning = Long.parseLong(raw);
            case EXECUTION_INTERVAL_TICKS -> executionInterval = Long.parseLong(raw);
            case NIGHT_RESOLUTION_PROMPT_TICKS -> prompt = Long.parseLong(raw);
            case EVENT_SPLASH_TICKS -> splash = Long.parseLong(raw);
        }
        GameConfig result = new GameConfig(morning, freeDay, meetingPositioning, meeting, postNomination,
            voterMin, voterMax, returnHome, night, grace, pullTicks, strength, slots, deadLimit, gameEnd,
            nomination, executionPositioning, executionInterval, prompt, splash);
        GameConfigValidator.validate(result);
        return result;
    }
}
