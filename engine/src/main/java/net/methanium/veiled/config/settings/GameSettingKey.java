package net.methanium.veiled.config.settings;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigBuilder;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigOverridesBuilder;
import net.methanium.veiled.config.model.LocatorBarMode;
import net.methanium.veiled.config.model.VeiledTicks;
import net.methanium.veiled.config.validation.ConfigValidationException;
import net.methanium.veiled.config.validation.ConfigValidationIssue;

import java.util.Arrays;

public enum GameSettingKey {
    MORNING_TICKS("morningTicks", SettingType.TICKS, GameConfig::morningTicks, GameConfigOverrides::morningTicks) { public void set(GameConfigBuilder b, String raw) { b.morningTicks = ticks(raw); } },
    FREE_DAY_TICKS("freeDayTicks", SettingType.TICKS, GameConfig::freeDayTicks, GameConfigOverrides::freeDayTicks) { public void set(GameConfigBuilder b, String raw) { b.freeDayTicks = ticks(raw); } },
    MEETING_POSITIONING_TICKS("meetingPositioningTicks", SettingType.TICKS, GameConfig::meetingPositioningTicks, GameConfigOverrides::meetingPositioningTicks) { public void set(GameConfigBuilder b, String raw) { b.meetingPositioningTicks = ticks(raw); } },
    MEETING_TICKS("meetingTicks", SettingType.TICKS, GameConfig::meetingTicks, GameConfigOverrides::meetingTicks) { public void set(GameConfigBuilder b, String raw) { b.meetingTicks = ticks(raw); } },
    POST_NOMINATION_MINIMUM_TICKS("postNominationMinimumTicks", SettingType.TICKS, GameConfig::postNominationMinimumTicks, GameConfigOverrides::postNominationMinimumTicks) { public void set(GameConfigBuilder b, String raw) { b.postNominationMinimumTicks = ticks(raw); } },
    NOMINATION_RETURN_TO_SEATS_TICKS("nominationReturnToSeatsTicks", SettingType.TICKS, GameConfig::nominationReturnToSeatsTicks, GameConfigOverrides::nominationReturnToSeatsTicks) { public void set(GameConfigBuilder b, String raw) { b.nominationReturnToSeatsTicks = ticks(raw); } },
    VOTER_TURN_MIN_TICKS("voterTurnMinTicks", SettingType.TICKS, GameConfig::voterTurnMinTicks, GameConfigOverrides::voterTurnMinTicks) { public void set(GameConfigBuilder b, String raw) { b.voterTurnMinTicks = ticks(raw); } },
    VOTER_TURN_MAX_TICKS("voterTurnMaxTicks", SettingType.TICKS, GameConfig::voterTurnMaxTicks, GameConfigOverrides::voterTurnMaxTicks) { public void set(GameConfigBuilder b, String raw) { b.voterTurnMaxTicks = ticks(raw); } },
    VOTER_TURN_STEP_TICKS("voterTurnStepTicks", SettingType.TICKS, GameConfig::voterTurnStepTicks, GameConfigOverrides::voterTurnStepTicks) { public void set(GameConfigBuilder b, String raw) { b.voterTurnStepTicks = ticks(raw); } },
    RETURN_HOME_TICKS("returnHomeTicks", SettingType.TICKS, GameConfig::returnHomeTicks, GameConfigOverrides::returnHomeTicks) { public void set(GameConfigBuilder b, String raw) { b.returnHomeTicks = ticks(raw); } },
    NIGHT_MINIMUM_TICKS("nightMinimumTicks", SettingType.TICKS, GameConfig::nightMinimumTicks, GameConfigOverrides::nightMinimumTicks) { public void set(GameConfigBuilder b, String raw) { b.nightMinimumTicks = ticks(raw); } },
    POSITION_CORRECTION_GRACE_TICKS("positionCorrectionGraceTicks", SettingType.TICKS, GameConfig::positionCorrectionGraceTicks, GameConfigOverrides::positionCorrectionGraceTicks) { public void set(GameConfigBuilder b, String raw) { b.positionCorrectionGraceTicks = ticks(raw); } },
    CONFIGURED_EXECUTION_SLOTS("configuredExecutionSlots", SettingType.INTEGER, GameConfig::configuredExecutionSlots, GameConfigOverrides::configuredExecutionSlots) { public void set(GameConfigBuilder b, String raw) { b.configuredExecutionSlots = Integer.parseInt(raw); } },
    DEAD_YES_VOTE_LIMIT("deadYesVoteLimit", SettingType.INTEGER, GameConfig::deadYesVoteLimit, GameConfigOverrides::deadYesVoteLimit) { public void set(GameConfigBuilder b, String raw) { b.deadYesVoteLimit = Integer.parseInt(raw); } },
    GAME_END_TICKS("gameEndTicks", SettingType.TICKS, GameConfig::gameEndTicks, GameConfigOverrides::gameEndTicks) { public void set(GameConfigBuilder b, String raw) { b.gameEndTicks = ticks(raw); } },
    MATCH_END_RESULT_HOLD_TICKS("matchEndResultHoldTicks", SettingType.TICKS, c -> c.matchEnd().resultHoldTicks(), o -> o.matchEnd() == null ? null : o.matchEnd().resultHoldTicks()) { public void set(GameConfigBuilder b, String raw) { b.matchEnd = new net.methanium.veiled.config.model.MatchEndTiming(ticks(raw), b.matchEnd.titleLeadTicks(), b.matchEnd.entryGapTicks(), b.matchEnd.finalHoldTicks()); } },
    MATCH_END_TITLE_LEAD_TICKS("matchEndTitleLeadTicks", SettingType.TICKS, c -> c.matchEnd().titleLeadTicks(), o -> o.matchEnd() == null ? null : o.matchEnd().titleLeadTicks()) { public void set(GameConfigBuilder b, String raw) { b.matchEnd = new net.methanium.veiled.config.model.MatchEndTiming(b.matchEnd.resultHoldTicks(), ticks(raw), b.matchEnd.entryGapTicks(), b.matchEnd.finalHoldTicks()); } },
    MATCH_END_ENTRY_GAP_TICKS("matchEndEntryGapTicks", SettingType.TICKS, c -> c.matchEnd().entryGapTicks(), o -> o.matchEnd() == null ? null : o.matchEnd().entryGapTicks()) { public void set(GameConfigBuilder b, String raw) { b.matchEnd = new net.methanium.veiled.config.model.MatchEndTiming(b.matchEnd.resultHoldTicks(), b.matchEnd.titleLeadTicks(), ticks(raw), b.matchEnd.finalHoldTicks()); } },
    MATCH_END_FINAL_HOLD_TICKS("matchEndFinalHoldTicks", SettingType.TICKS, c -> c.matchEnd().finalHoldTicks(), o -> o.matchEnd() == null ? null : o.matchEnd().finalHoldTicks()) { public void set(GameConfigBuilder b, String raw) { b.matchEnd = new net.methanium.veiled.config.model.MatchEndTiming(b.matchEnd.resultHoldTicks(), b.matchEnd.titleLeadTicks(), b.matchEnd.entryGapTicks(), ticks(raw)); } },
    END_CLEAR_COST("endClearCost", SettingType.INTEGER, c -> c.matchEndAudio().clearCost(), o -> o.matchEndAudio() == null ? null : o.matchEndAudio().clearCost()) {
        public void set(GameConfigBuilder b, String raw) {
            b.matchEndAudio = new net.methanium.veiled.config.model.MatchEndAudioSettings(Integer.parseInt(raw), b.matchEndAudio.outerCost(), b.matchEndAudio.farLowPassAlpha());
        }
    },
    END_OUTER_COST("endOuterCost", SettingType.INTEGER, c -> c.matchEndAudio().outerCost(), o -> o.matchEndAudio() == null ? null : o.matchEndAudio().outerCost()) {
        public void set(GameConfigBuilder b, String raw) {
            b.matchEndAudio = new net.methanium.veiled.config.model.MatchEndAudioSettings(b.matchEndAudio.clearCost(), Integer.parseInt(raw), b.matchEndAudio.farLowPassAlpha());
        }
    },
    END_FAR_LOW_PASS_ALPHA("endFarLowPassAlpha", SettingType.DECIMAL, c -> c.matchEndAudio().farLowPassAlpha(), o -> o.matchEndAudio() == null ? null : o.matchEndAudio().farLowPassAlpha()) {
        public void set(GameConfigBuilder b, String raw) {
            b.matchEndAudio = new net.methanium.veiled.config.model.MatchEndAudioSettings(b.matchEndAudio.clearCost(), b.matchEndAudio.outerCost(), Double.parseDouble(raw));
        }
    },
    NOMINATION_DELAY_TICKS("nominationDelayTicks", SettingType.TICKS, GameConfig::nominationDelayTicks, GameConfigOverrides::nominationDelayTicks) { public void set(GameConfigBuilder b, String raw) { b.nominationDelayTicks = ticks(raw); } },
    EXECUTION_POSITIONING_TICKS("executionPositioningTicks", SettingType.TICKS, GameConfig::executionPositioningTicks, GameConfigOverrides::executionPositioningTicks) { public void set(GameConfigBuilder b, String raw) { b.executionPositioningTicks = ticks(raw); } },
    EXECUTION_INTERVAL_TICKS("executionIntervalTicks", SettingType.TICKS, GameConfig::executionIntervalTicks, GameConfigOverrides::executionIntervalTicks) { public void set(GameConfigBuilder b, String raw) { b.executionIntervalTicks = ticks(raw); } },
    TRIGGERED_PROMPT_TIMEOUT_TICKS("triggeredPromptTimeoutTicks", SettingType.TICKS, GameConfig::triggeredPromptTimeoutTicks, GameConfigOverrides::triggeredPromptTimeoutTicks) { public void set(GameConfigBuilder b, String raw) { b.triggeredPromptTimeoutTicks = ticks(raw); } },
    EVENT_SPLASH_TICKS("eventSplashTicks", SettingType.TICKS, GameConfig::eventSplashTicks, GameConfigOverrides::eventSplashTicks) { public void set(GameConfigBuilder b, String raw) { b.eventSplashTicks = ticks(raw); } },
    VOTING_POPUP_TICKS("votingPopupTicks", SettingType.TICKS, GameConfig::votingPopupTicks, GameConfigOverrides::votingPopupTicks) { public void set(GameConfigBuilder b, String raw) { b.votingPopupTicks = ticks(raw); } },
    MAX_NOMINATIONS_BY_PLAYER("maxNominationsByPlayer", SettingType.INTEGER, GameConfig::maxNominationsByPlayer, GameConfigOverrides::maxNominationsByPlayer) { public void set(GameConfigBuilder b, String raw) { b.maxNominationsByPlayer = Integer.parseInt(raw); } },
    MAX_NOMINATIONS_OF_PLAYER("maxNominationsOfPlayer", SettingType.INTEGER, GameConfig::maxNominationsOfPlayer, GameConfigOverrides::maxNominationsOfPlayer) { public void set(GameConfigBuilder b, String raw) { b.maxNominationsOfPlayer = Integer.parseInt(raw); } },
    MAX_EARLY_END_CALLS_BY_PLAYER("maxEarlyEndCallsByPlayer", SettingType.INTEGER, GameConfig::maxEarlyEndCallsByPlayer, GameConfigOverrides::maxEarlyEndCallsByPlayer) { public void set(GameConfigBuilder b, String raw) { b.maxEarlyEndCallsByPlayer = Integer.parseInt(raw); } },
    EARLY_END_VOTE_TICKS("earlyEndVoteTicks", SettingType.TICKS, GameConfig::earlyEndVoteTicks, GameConfigOverrides::earlyEndVoteTicks) { public void set(GameConfigBuilder b, String raw) { b.earlyEndVoteTicks = ticks(raw); } },
    DEFENDER_VOICE_GAIN("defenderVoiceGain", SettingType.DECIMAL, GameConfig::defenderVoiceGain, GameConfigOverrides::defenderVoiceGain) { public void set(GameConfigBuilder b, String raw) { b.defenderVoiceGain = Double.parseDouble(raw); } },
    LOCATOR_BAR_MODE("locatorBarMode", SettingType.CHOICE, GameConfig::locatorBarMode, GameConfigOverrides::locatorBarMode) {
        public void set(GameConfigBuilder b, String raw) { b.locatorBarMode = (LocatorBarMode) parse(raw); }
    };

    public enum SettingType { TICKS, INTEGER, DECIMAL, BOOLEAN, CHOICE }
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
    public java.util.List<String> allowedValues() {
        return this == LOCATOR_BAR_MODE
            ? Arrays.stream(LocatorBarMode.values()).map(Enum::name).toList() : java.util.List.of();
    }
    public GameSettingSection section() {
        return switch (this) {
            case MORNING_TICKS, FREE_DAY_TICKS, MEETING_POSITIONING_TICKS, MEETING_TICKS,
                 POST_NOMINATION_MINIMUM_TICKS, NOMINATION_RETURN_TO_SEATS_TICKS, VOTER_TURN_MIN_TICKS, VOTER_TURN_MAX_TICKS,
                 VOTER_TURN_STEP_TICKS, RETURN_HOME_TICKS, NIGHT_MINIMUM_TICKS, NOMINATION_DELAY_TICKS,
                 EXECUTION_POSITIONING_TICKS, EXECUTION_INTERVAL_TICKS, EARLY_END_VOTE_TICKS -> GameSettingSection.TIMING;
            case CONFIGURED_EXECUTION_SLOTS, DEAD_YES_VOTE_LIMIT, MAX_NOMINATIONS_BY_PLAYER,
                 MAX_NOMINATIONS_OF_PLAYER, MAX_EARLY_END_CALLS_BY_PLAYER -> GameSettingSection.MATCH_RULES;
            case POSITION_CORRECTION_GRACE_TICKS -> GameSettingSection.MOVEMENT;
            case END_CLEAR_COST, END_OUTER_COST, END_FAR_LOW_PASS_ALPHA, GAME_END_TICKS, MATCH_END_RESULT_HOLD_TICKS, MATCH_END_TITLE_LEAD_TICKS, MATCH_END_ENTRY_GAP_TICKS, MATCH_END_FINAL_HOLD_TICKS, EVENT_SPLASH_TICKS, VOTING_POPUP_TICKS, LOCATOR_BAR_MODE -> GameSettingSection.PRESENTATION;
            case TRIGGERED_PROMPT_TIMEOUT_TICKS -> GameSettingSection.PROMPTS;
            case DEFENDER_VOICE_GAIN -> GameSettingSection.VOICE;
        };
    }
    public java.util.Optional<String> ownerRoleId() {
        return switch (this) {
            default -> java.util.Optional.empty();
        };
    }
    public boolean globalSetting() { return ownerRoleId().isEmpty(); }
    public Object value(GameConfig config) { return getter.apply(config); }
    public Object overrideValue(GameConfigOverrides overrides) { return overrides == null ? null : overrideGetter.apply(overrides); }
    public abstract void set(GameConfigBuilder builder, String raw);
    public Object parse(String raw) {
        try {
            return switch (type) {
                case TICKS -> SettingParser.ticks(raw);
                case INTEGER -> Integer.parseInt(raw);
                case DECIMAL -> Double.parseDouble(raw);
                case BOOLEAN -> bool(raw);
                case CHOICE -> LocatorBarMode.valueOf(raw.toUpperCase(java.util.Locale.ROOT));
            };
        } catch (IllegalArgumentException invalid) {
            throw new ConfigValidationException(java.util.List.of(new ConfigValidationIssue("invalid_input", id, id, raw)));
        }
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
            case NOMINATION_RETURN_TO_SEATS_TICKS -> b.nominationReturnToSeatsTicks = (Long) v;
            case VOTER_TURN_MIN_TICKS -> b.voterTurnMinTicks = (Long) v;
            case VOTER_TURN_MAX_TICKS -> b.voterTurnMaxTicks = (Long) v;
            case VOTER_TURN_STEP_TICKS -> b.voterTurnStepTicks = (Long) v;
            case RETURN_HOME_TICKS -> b.returnHomeTicks = (Long) v;
            case NIGHT_MINIMUM_TICKS -> b.nightMinimumTicks = (Long) v;
            case POSITION_CORRECTION_GRACE_TICKS -> b.positionCorrectionGraceTicks = (Long) v;
            case CONFIGURED_EXECUTION_SLOTS -> b.configuredExecutionSlots = (Integer) v;
            case DEAD_YES_VOTE_LIMIT -> b.deadYesVoteLimit = (Integer) v;
            case GAME_END_TICKS -> b.gameEndTicks = (Long) v;
            case MATCH_END_RESULT_HOLD_TICKS -> {
                var old = b.matchEnd == null ? new net.methanium.veiled.config.model.MatchEndTimingOverrides(null, null, null, null) : b.matchEnd;
                b.matchEnd = new net.methanium.veiled.config.model.MatchEndTimingOverrides((Long) v, old.titleLeadTicks(), old.entryGapTicks(), old.finalHoldTicks());
            }
            case MATCH_END_TITLE_LEAD_TICKS -> {
                var old = b.matchEnd == null ? new net.methanium.veiled.config.model.MatchEndTimingOverrides(null, null, null, null) : b.matchEnd;
                b.matchEnd = new net.methanium.veiled.config.model.MatchEndTimingOverrides(old.resultHoldTicks(), (Long) v, old.entryGapTicks(), old.finalHoldTicks());
            }
            case MATCH_END_ENTRY_GAP_TICKS -> {
                var old = b.matchEnd == null ? new net.methanium.veiled.config.model.MatchEndTimingOverrides(null, null, null, null) : b.matchEnd;
                b.matchEnd = new net.methanium.veiled.config.model.MatchEndTimingOverrides(old.resultHoldTicks(), old.titleLeadTicks(), (Long) v, old.finalHoldTicks());
            }
            case MATCH_END_FINAL_HOLD_TICKS -> {
                var old = b.matchEnd == null ? new net.methanium.veiled.config.model.MatchEndTimingOverrides(null, null, null, null) : b.matchEnd;
                b.matchEnd = new net.methanium.veiled.config.model.MatchEndTimingOverrides(old.resultHoldTicks(), old.titleLeadTicks(), old.entryGapTicks(), (Long) v);
            }
            case END_CLEAR_COST -> {
                var old = b.matchEndAudio == null ? new net.methanium.veiled.config.model.MatchEndAudioOverrides(null, null, null) : b.matchEndAudio;
                b.matchEndAudio = new net.methanium.veiled.config.model.MatchEndAudioOverrides((Integer) v, old.outerCost(), old.farLowPassAlpha());
            }
            case END_OUTER_COST -> {
                var old = b.matchEndAudio == null ? new net.methanium.veiled.config.model.MatchEndAudioOverrides(null, null, null) : b.matchEndAudio;
                b.matchEndAudio = new net.methanium.veiled.config.model.MatchEndAudioOverrides(old.clearCost(), (Integer) v, old.farLowPassAlpha());
            }
            case END_FAR_LOW_PASS_ALPHA -> {
                var old = b.matchEndAudio == null ? new net.methanium.veiled.config.model.MatchEndAudioOverrides(null, null, null) : b.matchEndAudio;
                b.matchEndAudio = new net.methanium.veiled.config.model.MatchEndAudioOverrides(old.clearCost(), old.outerCost(), (Double) v);
            }
            case NOMINATION_DELAY_TICKS -> b.nominationDelayTicks = (Long) v;
            case EXECUTION_POSITIONING_TICKS -> b.executionPositioningTicks = (Long) v;
            case EXECUTION_INTERVAL_TICKS -> b.executionIntervalTicks = (Long) v;
            case TRIGGERED_PROMPT_TIMEOUT_TICKS -> b.triggeredPromptTimeoutTicks = (Long) v;
            case EVENT_SPLASH_TICKS -> b.eventSplashTicks = (Long) v;
            case VOTING_POPUP_TICKS -> b.votingPopupTicks = (Long) v;
            case MAX_NOMINATIONS_BY_PLAYER -> b.maxNominationsByPlayer = (Integer) v;
            case MAX_NOMINATIONS_OF_PLAYER -> b.maxNominationsOfPlayer = (Integer) v;
            case MAX_EARLY_END_CALLS_BY_PLAYER -> b.maxEarlyEndCallsByPlayer = (Integer) v;
            case EARLY_END_VOTE_TICKS -> b.earlyEndVoteTicks = (Long) v;
            case DEFENDER_VOICE_GAIN -> b.defenderVoiceGain = (Double) v;
            case LOCATOR_BAR_MODE -> b.locatorBarMode = (LocatorBarMode) v;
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
