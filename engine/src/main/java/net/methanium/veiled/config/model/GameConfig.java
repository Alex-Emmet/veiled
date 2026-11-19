package net.methanium.veiled.config.model;

import net.methanium.veiled.config.role.RoleRuleConfig;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;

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
    public record PhaseTiming(
        long morningTicks,
        long freeDayTicks,
        long meetingPositioningTicks,
        long meetingTicks,
        long postNominationMinimumTicks,
        long nominationReturnToSeatsTicks,
        long returnHomeTicks,
        long nightMinimumTicks,
        long positionCorrectionGraceTicks,
        long gameEndTicks,
        long nominationDelayTicks,
        long executionPositioningTicks,
        long executionIntervalTicks,
        long triggeredPromptTimeoutTicks,
        long eventSplashTicks,
        long votingPopupTicks
    ) {}

    public record VotingPolicy(
        long voterTurnMinTicks,
        long voterTurnMaxTicks,
        long voterTurnStepTicks,
        int configuredExecutionSlots,
        int deadYesVoteLimit,
        int maxNominationsByPlayer,
        int maxNominationsOfPlayer,
        int maxEarlyEndCallsByPlayer,
        long earlyEndVoteTicks
    ) {}

    public GameConfig(PhaseTiming timing,
            VotingPolicy voting,
            double defenderVoiceGain,
            LocatorBarMode locatorBarMode,
            RoleRuleConfig roleRules,
            net.methanium.veiled.game.items.economy.EconomyConfig economy,
            MatchEndTiming matchEnd,
            MatchEndAudioSettings matchEndAudio) {
        this(timing.morningTicks(),
            timing.freeDayTicks(),
            timing.meetingPositioningTicks(),
            timing.meetingTicks(),
            timing.postNominationMinimumTicks(),
            timing.nominationReturnToSeatsTicks(),
            voting.voterTurnMinTicks(),
            voting.voterTurnMaxTicks(),
            voting.voterTurnStepTicks(),
            timing.returnHomeTicks(),
            timing.nightMinimumTicks(),
            timing.positionCorrectionGraceTicks(),
            voting.configuredExecutionSlots(),
            voting.deadYesVoteLimit(),
            timing.gameEndTicks(),
            timing.nominationDelayTicks(),
            timing.executionPositioningTicks(),
            timing.executionIntervalTicks(),
            timing.triggeredPromptTimeoutTicks(),
            timing.eventSplashTicks(),
            timing.votingPopupTicks(),
            voting.maxNominationsByPlayer(),
            voting.maxNominationsOfPlayer(),
            voting.maxEarlyEndCallsByPlayer(),
            voting.earlyEndVoteTicks(),
            defenderVoiceGain,
            locatorBarMode,
            roleRules,
            economy,
            matchEnd,
            matchEndAudio);
    }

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

    public int generalDayNumber() { return CoreRoleRuleSettings.GENERAL_DAY_NUMBER.configuredValue(roleRules); }
    public int hitmanTargetListLength() { return CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH.configuredValue(roleRules); }
    public boolean hitmanPublicTargetList() { return CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST.configuredValue(roleRules); }
    public boolean hitmanShowProgress() { return CoreRoleRuleSettings.HITMAN_SHOW_PROGRESS.configuredValue(roleRules); }
    public int hunterTrophyThreshold() { return CoreRoleRuleSettings.HUNTER_TROPHY_THRESHOLD.configuredValue(roleRules); }
    public int devourerWinThreshold() { return CoreRoleRuleSettings.DEVOURER_WIN_THRESHOLD.configuredValue(roleRules); }
    public int plagueInfectionInterval() { return CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL.configuredValue(roleRules); }
    public boolean plagueSpreadBothDirections() { return CoreRoleRuleSettings.PLAGUE_SPREAD_BOTH_DIRECTIONS.configuredValue(roleRules); }
    public int martyrStartDay() { return CoreRoleRuleSettings.MARTYR_START_DAY.configuredValue(roleRules); }
    public int demagogueExecutionThreshold() { return CoreRoleRuleSettings.DEMAGOGUE_EXECUTION_THRESHOLD.configuredValue(roleRules); }
    public boolean provocateurCopiesNightInformation() { return CoreRoleRuleSettings.PROVOCATEUR_COPIES_NIGHT_INFORMATION.configuredValue(roleRules); }
}
