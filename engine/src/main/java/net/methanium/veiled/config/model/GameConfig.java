package net.methanium.veiled.config.model;

import net.methanium.veiled.config.role.RoleRuleConfig;

public record GameConfig(
    long morningTicks,
    long freeDayTicks,
    long meetingPositioningTicks,
    long meetingTicks,
    long postNominationMinimumTicks,
    long nominationReturnToSeatsTicks,
    long voterTurnMinTicks,
    long voterTurnMaxTicks,
    long voterTurnStepTicks,
    long returnHomeTicks,
    long nightMinimumTicks,
    long positionCorrectionGraceTicks,
    int configuredExecutionSlots,
    int deadYesVoteLimit,
    long gameEndTicks,
    long nominationDelayTicks,
    long executionPositioningTicks,
    long executionIntervalTicks,
    long triggeredPromptTimeoutTicks,
    long eventSplashTicks,
    long votingPopupTicks,
    int maxNominationsByPlayer,
    int maxNominationsOfPlayer,
    int maxEarlyEndCallsByPlayer,
    long earlyEndVoteTicks,
    double defenderVoiceGain,
    LocatorBarMode locatorBarMode,
    RoleRuleConfig roleRules,
    net.methanium.veiled.game.items.economy.EconomyConfig economy,
    MatchEndTiming matchEnd,
    MatchEndAudioSettings matchEndAudio
) {
    public GameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks, long meetingTicks,
            long postNominationMinimumTicks, long nominationReturnToSeatsTicks, long voterTurnMinTicks,
            long voterTurnMaxTicks, long voterTurnStepTicks, long returnHomeTicks, long nightMinimumTicks,
            long positionCorrectionGraceTicks, int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long triggeredPromptTimeoutTicks, long eventSplashTicks, long votingPopupTicks,
            int maxNominationsByPlayer, int maxNominationsOfPlayer, int maxEarlyEndCallsByPlayer,
            long earlyEndVoteTicks, double defenderVoiceGain, LocatorBarMode locatorBarMode,
            RoleRuleConfig roleRules) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks,
            nominationReturnToSeatsTicks, voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks,
            nightMinimumTicks, positionCorrectionGraceTicks, configuredExecutionSlots, deadYesVoteLimit,
            gameEndTicks, nominationDelayTicks, executionPositioningTicks, executionIntervalTicks,
            triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks, maxNominationsByPlayer,
            maxNominationsOfPlayer, maxEarlyEndCallsByPlayer, earlyEndVoteTicks, defenderVoiceGain,
            locatorBarMode, roleRules, null, null, null);
    }

    public GameConfig {
        if (locatorBarMode == null) locatorBarMode = LocatorBarMode.DOTS;
        if (roleRules == null) roleRules = defaultRoleRules();
        if (economy == null) economy = net.methanium.veiled.game.items.economy.EconomyConfig.defaults();
        if (matchEnd == null) matchEnd = MatchEndTiming.defaults();
        if (matchEndAudio == null) matchEndAudio = MatchEndAudioSettings.defaults();
    }

    private static RoleRuleConfig defaultRoleRules() {
        return net.methanium.veiled.config.role.CoreRoleRuleSettings.defaults();
    }

    private int integerRule(String id) { String value = roleRules.raw(id); return value == null ? 0 : Integer.parseInt(value); }
    private boolean booleanRule(String id) { String value = roleRules.raw(id); return value == null ? id.equals("hitmanShowProgress") || id.equals("provocateurCopiesNightInformation") : Boolean.parseBoolean(value); }
    public int generalDayNumber() { return integerRule("generalDayNumber"); }
    public int hitmanTargetListLength() { return integerRule("hitmanTargetListLength"); }
    public boolean hitmanPublicTargetList() { return booleanRule("hitmanPublicTargetList"); }
    public boolean hitmanShowProgress() { return booleanRule("hitmanShowProgress"); }
    public int hunterTrophyThreshold() { return integerRule("hunterTrophyThreshold"); }
    public int devourerWinThreshold() { return integerRule("devourerWinThreshold"); }
    public int plagueInfectionInterval() { return integerRule("plagueInfectionInterval"); }
    public boolean plagueSpreadBothDirections() { return booleanRule("plagueSpreadBothDirections"); }
    public int martyrStartDay() { return integerRule("martyrStartDay"); }
    public int demagogueExecutionThreshold() { return integerRule("demagogueExecutionThreshold"); }
    public boolean provocateurCopiesNightInformation() { return booleanRule("provocateurCopiesNightInformation"); }
}
