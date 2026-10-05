package net.methanium.veiled.config;

import java.util.Arrays;

public enum GameSettingKey {
    MORNING_TICKS("morningTicks", SettingType.TICKS, GameConfig::morningTicks, GameConfigOverrides::morningTicks) { public void set(GameConfigBuilder b, String raw) { b.morningTicks = ticks(raw); } },
    FREE_DAY_TICKS("freeDayTicks", SettingType.TICKS, GameConfig::freeDayTicks, GameConfigOverrides::freeDayTicks) { public void set(GameConfigBuilder b, String raw) { b.freeDayTicks = ticks(raw); } },
    MEETING_POSITIONING_TICKS("meetingPositioningTicks", SettingType.TICKS, GameConfig::meetingPositioningTicks, GameConfigOverrides::meetingPositioningTicks) { public void set(GameConfigBuilder b, String raw) { b.meetingPositioningTicks = ticks(raw); } },
    MEETING_TICKS("meetingTicks", SettingType.TICKS, GameConfig::meetingTicks, GameConfigOverrides::meetingTicks) { public void set(GameConfigBuilder b, String raw) { b.meetingTicks = ticks(raw); } },
    POST_NOMINATION_MINIMUM_TICKS("postNominationMinimumTicks", SettingType.TICKS, GameConfig::postNominationMinimumTicks, GameConfigOverrides::postNominationMinimumTicks) { public void set(GameConfigBuilder b, String raw) { b.postNominationMinimumTicks = ticks(raw); } },
    VOTER_TURN_MIN_TICKS("voterTurnMinTicks", SettingType.TICKS, GameConfig::voterTurnMinTicks, GameConfigOverrides::voterTurnMinTicks) { public void set(GameConfigBuilder b, String raw) { b.voterTurnMinTicks = ticks(raw); } },
    VOTER_TURN_MAX_TICKS("voterTurnMaxTicks", SettingType.TICKS, GameConfig::voterTurnMaxTicks, GameConfigOverrides::voterTurnMaxTicks) { public void set(GameConfigBuilder b, String raw) { b.voterTurnMaxTicks = ticks(raw); } },
    VOTER_TURN_STEP_TICKS("voterTurnStepTicks", SettingType.TICKS, GameConfig::voterTurnStepTicks, GameConfigOverrides::voterTurnStepTicks) { public void set(GameConfigBuilder b, String raw) { b.voterTurnStepTicks = ticks(raw); } },
    RETURN_HOME_TICKS("returnHomeTicks", SettingType.TICKS, GameConfig::returnHomeTicks, GameConfigOverrides::returnHomeTicks) { public void set(GameConfigBuilder b, String raw) { b.returnHomeTicks = ticks(raw); } },
    NIGHT_MINIMUM_TICKS("nightMinimumTicks", SettingType.TICKS, GameConfig::nightMinimumTicks, GameConfigOverrides::nightMinimumTicks) { public void set(GameConfigBuilder b, String raw) { b.nightMinimumTicks = ticks(raw); } },
    POSITION_CORRECTION_GRACE_TICKS("positionCorrectionGraceTicks", SettingType.TICKS, GameConfig::positionCorrectionGraceTicks, GameConfigOverrides::positionCorrectionGraceTicks) { public void set(GameConfigBuilder b, String raw) { b.positionCorrectionGraceTicks = ticks(raw); } },
    POSITION_PULL_TICKS("positionPullTicks", SettingType.TICKS, GameConfig::positionPullTicks, GameConfigOverrides::positionPullTicks) { public void set(GameConfigBuilder b, String raw) { b.positionPullTicks = ticks(raw); } },
    PULL_STRENGTH("pullStrength", SettingType.DECIMAL, GameConfig::pullStrength, GameConfigOverrides::pullStrength) { public void set(GameConfigBuilder b, String raw) { b.pullStrength = Double.parseDouble(raw); } },
    CONFIGURED_EXECUTION_SLOTS("configuredExecutionSlots", SettingType.INTEGER, GameConfig::configuredExecutionSlots, GameConfigOverrides::configuredExecutionSlots) { public void set(GameConfigBuilder b, String raw) { b.configuredExecutionSlots = Integer.parseInt(raw); } },
    DEAD_YES_VOTE_LIMIT("deadYesVoteLimit", SettingType.INTEGER, GameConfig::deadYesVoteLimit, GameConfigOverrides::deadYesVoteLimit) { public void set(GameConfigBuilder b, String raw) { b.deadYesVoteLimit = Integer.parseInt(raw); } },
    GAME_END_TICKS("gameEndTicks", SettingType.TICKS, GameConfig::gameEndTicks, GameConfigOverrides::gameEndTicks) { public void set(GameConfigBuilder b, String raw) { b.gameEndTicks = ticks(raw); } },
    NOMINATION_DELAY_TICKS("nominationDelayTicks", SettingType.TICKS, GameConfig::nominationDelayTicks, GameConfigOverrides::nominationDelayTicks) { public void set(GameConfigBuilder b, String raw) { b.nominationDelayTicks = ticks(raw); } },
    EXECUTION_POSITIONING_TICKS("executionPositioningTicks", SettingType.TICKS, GameConfig::executionPositioningTicks, GameConfigOverrides::executionPositioningTicks) { public void set(GameConfigBuilder b, String raw) { b.executionPositioningTicks = ticks(raw); } },
    EXECUTION_INTERVAL_TICKS("executionIntervalTicks", SettingType.TICKS, GameConfig::executionIntervalTicks, GameConfigOverrides::executionIntervalTicks) { public void set(GameConfigBuilder b, String raw) { b.executionIntervalTicks = ticks(raw); } },
    TRIGGERED_PROMPT_TIMEOUT_TICKS("triggeredPromptTimeoutTicks", SettingType.TICKS, GameConfig::triggeredPromptTimeoutTicks, GameConfigOverrides::triggeredPromptTimeoutTicks) { public void set(GameConfigBuilder b, String raw) { b.triggeredPromptTimeoutTicks = ticks(raw); } },
    EVENT_SPLASH_TICKS("eventSplashTicks", SettingType.TICKS, GameConfig::eventSplashTicks, GameConfigOverrides::eventSplashTicks) { public void set(GameConfigBuilder b, String raw) { b.eventSplashTicks = ticks(raw); } },
    VOTING_POPUP_TICKS("votingPopupTicks", SettingType.TICKS, GameConfig::votingPopupTicks, GameConfigOverrides::votingPopupTicks) { public void set(GameConfigBuilder b, String raw) { b.votingPopupTicks = ticks(raw); } },
    ACTION_REJECTED_POPUP_TICKS("actionRejectedPopupTicks", SettingType.TICKS, GameConfig::actionRejectedPopupTicks, GameConfigOverrides::actionRejectedPopupTicks) { public void set(GameConfigBuilder b, String raw) { b.actionRejectedPopupTicks = ticks(raw); } },
    MAX_NOMINATIONS_BY_PLAYER("maxNominationsByPlayer", SettingType.INTEGER, GameConfig::maxNominationsByPlayer, GameConfigOverrides::maxNominationsByPlayer) { public void set(GameConfigBuilder b, String raw) { b.maxNominationsByPlayer = Integer.parseInt(raw); } },
    MAX_NOMINATIONS_OF_PLAYER("maxNominationsOfPlayer", SettingType.INTEGER, GameConfig::maxNominationsOfPlayer, GameConfigOverrides::maxNominationsOfPlayer) { public void set(GameConfigBuilder b, String raw) { b.maxNominationsOfPlayer = Integer.parseInt(raw); } },
    MAX_EARLY_END_CALLS_BY_PLAYER("maxEarlyEndCallsByPlayer", SettingType.INTEGER, GameConfig::maxEarlyEndCallsByPlayer, GameConfigOverrides::maxEarlyEndCallsByPlayer) { public void set(GameConfigBuilder b, String raw) { b.maxEarlyEndCallsByPlayer = Integer.parseInt(raw); } },
    EARLY_END_VOTE_TICKS("earlyEndVoteTicks", SettingType.TICKS, GameConfig::earlyEndVoteTicks, GameConfigOverrides::earlyEndVoteTicks) { public void set(GameConfigBuilder b, String raw) { b.earlyEndVoteTicks = ticks(raw); } },
    GENERAL_DAY_NUMBER("generalDayNumber", SettingType.INTEGER, GameConfig::generalDayNumber, GameConfigOverrides::generalDayNumber) { public void set(GameConfigBuilder b, String raw) { b.generalDayNumber = Integer.parseInt(raw); } },
    DEFENDER_VOICE_GAIN("defenderVoiceGain", SettingType.DECIMAL, GameConfig::defenderVoiceGain, GameConfigOverrides::defenderVoiceGain) { public void set(GameConfigBuilder b, String raw) { b.defenderVoiceGain = Double.parseDouble(raw); } },
    HITMAN_TARGET_LIST_LENGTH("hitmanTargetListLength", SettingType.INTEGER, GameConfig::hitmanTargetListLength, GameConfigOverrides::hitmanTargetListLength) { public void set(GameConfigBuilder b, String raw) { b.hitmanTargetListLength = Integer.parseInt(raw); } },
    HITMAN_PUBLIC_TARGET_LIST("hitmanPublicTargetList", SettingType.BOOLEAN, GameConfig::hitmanPublicTargetList, GameConfigOverrides::hitmanPublicTargetList) { public void set(GameConfigBuilder b, String raw) { b.hitmanPublicTargetList = bool(raw); } },
    HITMAN_SHOW_PROGRESS("hitmanShowProgress", SettingType.BOOLEAN, GameConfig::hitmanShowProgress, GameConfigOverrides::hitmanShowProgress) { public void set(GameConfigBuilder b, String raw) { b.hitmanShowProgress = bool(raw); } },
    HUNTER_TROPHY_THRESHOLD("hunterTrophyThreshold", SettingType.INTEGER, GameConfig::hunterTrophyThreshold, GameConfigOverrides::hunterTrophyThreshold) { public void set(GameConfigBuilder b, String raw) { b.hunterTrophyThreshold = Integer.parseInt(raw); } },
    DEVOURER_WIN_THRESHOLD("devourerWinThreshold", SettingType.INTEGER, GameConfig::devourerWinThreshold, GameConfigOverrides::devourerWinThreshold) { public void set(GameConfigBuilder b, String raw) { b.devourerWinThreshold = Integer.parseInt(raw); } },
    PLAGUE_INFECTION_INTERVAL("plagueInfectionInterval", SettingType.INTEGER, GameConfig::plagueInfectionInterval, GameConfigOverrides::plagueInfectionInterval) { public void set(GameConfigBuilder b, String raw) { b.plagueInfectionInterval = Integer.parseInt(raw); } },
    PLAGUE_SPREAD_BOTH_DIRECTIONS("plagueSpreadBothDirections", SettingType.BOOLEAN, GameConfig::plagueSpreadBothDirections, GameConfigOverrides::plagueSpreadBothDirections) { public void set(GameConfigBuilder b, String raw) { b.plagueSpreadBothDirections = bool(raw); } },
    MARTYR_START_DAY("martyrStartDay", SettingType.INTEGER, GameConfig::martyrStartDay, GameConfigOverrides::martyrStartDay) { public void set(GameConfigBuilder b, String raw) { b.martyrStartDay = Integer.parseInt(raw); } },
    DEMAGOGUE_EXECUTION_THRESHOLD("demagogueExecutionThreshold", SettingType.INTEGER, GameConfig::demagogueExecutionThreshold, GameConfigOverrides::demagogueExecutionThreshold) { public void set(GameConfigBuilder b, String raw) { b.demagogueExecutionThreshold = Integer.parseInt(raw); } },
    PROVOCATEUR_COPIES_NIGHT_INFORMATION("provocateurCopiesNightInformation", SettingType.BOOLEAN, GameConfig::provocateurCopiesNightInformation, GameConfigOverrides::provocateurCopiesNightInformation) { public void set(GameConfigBuilder b, String raw) { b.provocateurCopiesNightInformation = bool(raw); } };

    public enum SettingType { TICKS, INTEGER, DECIMAL, BOOLEAN }
    private final String id;
    private final SettingType type;
    private final java.util.function.Function<GameConfig, Object> getter;
    private final java.util.function.Function<GameConfigOverrides, Object> overrideGetter;

    GameSettingKey(String id, SettingType type, java.util.function.Function<GameConfig, Object> getter,
            java.util.function.Function<GameConfigOverrides, Object> overrideGetter) {
        this.id = id; this.type = type; this.getter = getter; this.overrideGetter = overrideGetter;
    }
    private static long ticks(String raw) { return SettingParser.ticks(raw); }
    private static boolean bool(String raw) {
        if ("true".equalsIgnoreCase(raw)) return true;
        if ("false".equalsIgnoreCase(raw)) return false;
        throw new IllegalArgumentException("Expected true or false, got: " + raw);
    }
    public String id() { return id; }
    public SettingType type() { return type; }
    public GameSettingSection section() {
        return switch (this) {
            case MORNING_TICKS, FREE_DAY_TICKS, MEETING_POSITIONING_TICKS, MEETING_TICKS,
                 POST_NOMINATION_MINIMUM_TICKS, VOTER_TURN_MIN_TICKS, VOTER_TURN_MAX_TICKS,
                 VOTER_TURN_STEP_TICKS, RETURN_HOME_TICKS, NIGHT_MINIMUM_TICKS, NOMINATION_DELAY_TICKS,
                 EXECUTION_POSITIONING_TICKS, EXECUTION_INTERVAL_TICKS, EARLY_END_VOTE_TICKS -> GameSettingSection.TIMING;
            case CONFIGURED_EXECUTION_SLOTS, DEAD_YES_VOTE_LIMIT, MAX_NOMINATIONS_BY_PLAYER,
                 MAX_NOMINATIONS_OF_PLAYER, MAX_EARLY_END_CALLS_BY_PLAYER -> GameSettingSection.MATCH_RULES;
            case POSITION_CORRECTION_GRACE_TICKS, POSITION_PULL_TICKS, PULL_STRENGTH -> GameSettingSection.MOVEMENT;
            case GAME_END_TICKS, EVENT_SPLASH_TICKS, VOTING_POPUP_TICKS, ACTION_REJECTED_POPUP_TICKS -> GameSettingSection.PRESENTATION;
            case TRIGGERED_PROMPT_TIMEOUT_TICKS -> GameSettingSection.PROMPTS;
            case DEFENDER_VOICE_GAIN -> GameSettingSection.VOICE;
            case GENERAL_DAY_NUMBER, HITMAN_TARGET_LIST_LENGTH, HITMAN_PUBLIC_TARGET_LIST,
                 HITMAN_SHOW_PROGRESS, HUNTER_TROPHY_THRESHOLD, DEVOURER_WIN_THRESHOLD,
                 PLAGUE_INFECTION_INTERVAL, PLAGUE_SPREAD_BOTH_DIRECTIONS, MARTYR_START_DAY,
                 DEMAGOGUE_EXECUTION_THRESHOLD, PROVOCATEUR_COPIES_NIGHT_INFORMATION -> GameSettingSection.ROLE;
        };
    }
    public java.util.Optional<String> ownerRoleId() {
        return switch (this) {
            case GENERAL_DAY_NUMBER -> java.util.Optional.of("general");
            case HITMAN_TARGET_LIST_LENGTH, HITMAN_PUBLIC_TARGET_LIST, HITMAN_SHOW_PROGRESS -> java.util.Optional.of("hitman");
            case HUNTER_TROPHY_THRESHOLD -> java.util.Optional.of("hunter");
            case DEVOURER_WIN_THRESHOLD -> java.util.Optional.of("devourer");
            case PLAGUE_INFECTION_INTERVAL, PLAGUE_SPREAD_BOTH_DIRECTIONS -> java.util.Optional.of("plaguebearer");
            case MARTYR_START_DAY -> java.util.Optional.of("martyr");
            case DEMAGOGUE_EXECUTION_THRESHOLD -> java.util.Optional.of("demagogue");
            case PROVOCATEUR_COPIES_NIGHT_INFORMATION -> java.util.Optional.of("provocateur");
            default -> java.util.Optional.empty();
        };
    }
    public boolean globalSetting() { return ownerRoleId().isEmpty(); }
    public Object value(GameConfig config) { return getter.apply(config); }
    public Object overrideValue(GameConfigOverrides overrides) { return overrides == null ? null : overrideGetter.apply(overrides); }
    public abstract void set(GameConfigBuilder builder, String raw);
    public Object parse(String raw) {
        return switch (type) {
            case TICKS -> SettingParser.ticks(raw);
            case INTEGER -> Integer.parseInt(raw);
            case DECIMAL -> Double.parseDouble(raw);
            case BOOLEAN -> bool(raw);
        };
    }
    public void setOverride(GameConfigOverridesBuilder b, String raw) { assignOverride(b, parse(raw)); }
    public void clearOverride(GameConfigOverridesBuilder b) { assignOverride(b, null); }
    public String inputValue(Object value) {
        if (value == null) return "";
        if (type != SettingType.TICKS) return value.toString();
        long ticks = (Long) value;
        if (ticks % VeiledTicks.seconds(60) == 0) return (ticks / VeiledTicks.seconds(60)) + "m";
        if (ticks % VeiledTicks.SECOND == 0) return (ticks / VeiledTicks.SECOND) + "s";
        return ticks + "t";
    }
    private void assignOverride(GameConfigOverridesBuilder b, Object v) {
        switch (this) {
            case MORNING_TICKS -> b.morningTicks = (Long) v;
            case FREE_DAY_TICKS -> b.freeDayTicks = (Long) v;
            case MEETING_POSITIONING_TICKS -> b.meetingPositioningTicks = (Long) v;
            case MEETING_TICKS -> b.meetingTicks = (Long) v;
            case POST_NOMINATION_MINIMUM_TICKS -> b.postNominationMinimumTicks = (Long) v;
            case VOTER_TURN_MIN_TICKS -> b.voterTurnMinTicks = (Long) v;
            case VOTER_TURN_MAX_TICKS -> b.voterTurnMaxTicks = (Long) v;
            case VOTER_TURN_STEP_TICKS -> b.voterTurnStepTicks = (Long) v;
            case RETURN_HOME_TICKS -> b.returnHomeTicks = (Long) v;
            case NIGHT_MINIMUM_TICKS -> b.nightMinimumTicks = (Long) v;
            case POSITION_CORRECTION_GRACE_TICKS -> b.positionCorrectionGraceTicks = (Long) v;
            case POSITION_PULL_TICKS -> b.positionPullTicks = (Long) v;
            case PULL_STRENGTH -> b.pullStrength = (Double) v;
            case CONFIGURED_EXECUTION_SLOTS -> b.configuredExecutionSlots = (Integer) v;
            case DEAD_YES_VOTE_LIMIT -> b.deadYesVoteLimit = (Integer) v;
            case GAME_END_TICKS -> b.gameEndTicks = (Long) v;
            case NOMINATION_DELAY_TICKS -> b.nominationDelayTicks = (Long) v;
            case EXECUTION_POSITIONING_TICKS -> b.executionPositioningTicks = (Long) v;
            case EXECUTION_INTERVAL_TICKS -> b.executionIntervalTicks = (Long) v;
            case TRIGGERED_PROMPT_TIMEOUT_TICKS -> b.triggeredPromptTimeoutTicks = (Long) v;
            case EVENT_SPLASH_TICKS -> b.eventSplashTicks = (Long) v;
            case VOTING_POPUP_TICKS -> b.votingPopupTicks = (Long) v;
            case ACTION_REJECTED_POPUP_TICKS -> b.actionRejectedPopupTicks = (Long) v;
            case MAX_NOMINATIONS_BY_PLAYER -> b.maxNominationsByPlayer = (Integer) v;
            case MAX_NOMINATIONS_OF_PLAYER -> b.maxNominationsOfPlayer = (Integer) v;
            case MAX_EARLY_END_CALLS_BY_PLAYER -> b.maxEarlyEndCallsByPlayer = (Integer) v;
            case EARLY_END_VOTE_TICKS -> b.earlyEndVoteTicks = (Long) v;
            case GENERAL_DAY_NUMBER -> b.generalDayNumber = (Integer) v;
            case DEFENDER_VOICE_GAIN -> b.defenderVoiceGain = (Double) v;
            case HITMAN_TARGET_LIST_LENGTH -> b.hitmanTargetListLength = (Integer) v;
            case HITMAN_PUBLIC_TARGET_LIST -> b.hitmanPublicTargetList = (Boolean) v;
            case HITMAN_SHOW_PROGRESS -> b.hitmanShowProgress = (Boolean) v;
            case HUNTER_TROPHY_THRESHOLD -> b.hunterTrophyThreshold = (Integer) v;
            case DEVOURER_WIN_THRESHOLD -> b.devourerWinThreshold = (Integer) v;
            case PLAGUE_INFECTION_INTERVAL -> b.plagueInfectionInterval = (Integer) v;
            case PLAGUE_SPREAD_BOTH_DIRECTIONS -> b.plagueSpreadBothDirections = (Boolean) v;
            case MARTYR_START_DAY -> b.martyrStartDay = (Integer) v;
            case DEMAGOGUE_EXECUTION_THRESHOLD -> b.demagogueExecutionThreshold = (Integer) v;
            case PROVOCATEUR_COPIES_NIGHT_INFORMATION -> b.provocateurCopiesNightInformation = (Boolean) v;
        }
    }
    public String format(Object value) {
        if (value == null) return "";
        if (type != SettingType.TICKS) return value.toString();
        long ticks = (Long) value;
        long seconds = ticks / VeiledTicks.SECOND;
        return ticks % VeiledTicks.SECOND == 0 ? seconds + "s (" + ticks + " ticks)" : ticks + " ticks";
    }
    public static GameSettingKey require(String id) {
        return Arrays.stream(values()).filter(key -> key.id.equals(id)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown game setting: " + id));
    }
}
