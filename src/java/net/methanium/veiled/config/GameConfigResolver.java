package net.methanium.veiled.config;

import java.util.Objects;

public final class GameConfigResolver {
    private GameConfigResolver() {}

    public static GameConfig resolve(GameConfig defaults, GameConfigOverrides overrides) {
        Objects.requireNonNull(defaults, "defaults");
        if (overrides == null) overrides = GameConfigOverrides.none();
        return new GameConfig(
            value(overrides.morningTicks(), defaults.morningTicks()),
            value(overrides.freeDayTicks(), defaults.freeDayTicks()),
            value(overrides.meetingPositioningTicks(), defaults.meetingPositioningTicks()),
            value(overrides.meetingTicks(), defaults.meetingTicks()),
            value(overrides.postNominationMinimumTicks(), defaults.postNominationMinimumTicks()),
            value(overrides.voterTurnMinTicks(), defaults.voterTurnMinTicks()),
            value(overrides.voterTurnMaxTicks(), defaults.voterTurnMaxTicks()),
            value(overrides.voterTurnStepTicks(), defaults.voterTurnStepTicks()),
            value(overrides.returnHomeTicks(), defaults.returnHomeTicks()),
            value(overrides.nightMinimumTicks(), defaults.nightMinimumTicks()),
            value(overrides.positionCorrectionGraceTicks(), defaults.positionCorrectionGraceTicks()),
            value(overrides.positionPullTicks(), defaults.positionPullTicks()),
            value(overrides.pullStrength(), defaults.pullStrength()),
            value(overrides.configuredExecutionSlots(), defaults.configuredExecutionSlots()),
            value(overrides.deadYesVoteLimit(), defaults.deadYesVoteLimit()),
            value(overrides.gameEndTicks(), defaults.gameEndTicks()),
            value(overrides.nominationDelayTicks(), defaults.nominationDelayTicks()),
            value(overrides.executionPositioningTicks(), defaults.executionPositioningTicks()),
            value(overrides.executionIntervalTicks(), defaults.executionIntervalTicks()),
            value(overrides.triggeredPromptTimeoutTicks(), defaults.triggeredPromptTimeoutTicks()),
            value(overrides.eventSplashTicks(), defaults.eventSplashTicks()),
            value(overrides.votingPopupTicks(), defaults.votingPopupTicks()),
            value(overrides.actionRejectedPopupTicks(), defaults.actionRejectedPopupTicks()),
            value(overrides.maxNominationsByPlayer(), defaults.maxNominationsByPlayer()),
            value(overrides.maxNominationsOfPlayer(), defaults.maxNominationsOfPlayer()),
            value(overrides.maxEarlyEndCallsByPlayer(), defaults.maxEarlyEndCallsByPlayer()),
            value(overrides.earlyEndVoteTicks(), defaults.earlyEndVoteTicks()),
            value(overrides.generalDayNumber(), defaults.generalDayNumber()),
            value(overrides.defenderVoiceGain(), defaults.defenderVoiceGain()),
            value(overrides.hitmanTargetListLength(), defaults.hitmanTargetListLength()),
            value(overrides.hitmanPublicTargetList(), defaults.hitmanPublicTargetList()),
            value(overrides.hitmanShowProgress(), defaults.hitmanShowProgress()),
            value(overrides.hunterTrophyThreshold(), defaults.hunterTrophyThreshold()),
            value(overrides.devourerWinThreshold(), defaults.devourerWinThreshold()),
            value(overrides.plagueInfectionInterval(), defaults.plagueInfectionInterval()),
            value(overrides.plagueSpreadBothDirections(), defaults.plagueSpreadBothDirections()),
            value(overrides.martyrStartDay(), defaults.martyrStartDay()),
            value(overrides.demagogueExecutionThreshold(), defaults.demagogueExecutionThreshold()),
            value(overrides.provocateurCopiesNightInformation(), defaults.provocateurCopiesNightInformation()));
    }

    private static long value(Long override, long fallback) { return override == null ? fallback : override; }
    private static int value(Integer override, int fallback) { return override == null ? fallback : override; }
    private static double value(Double override, double fallback) { return override == null ? fallback : override; }
    private static boolean value(Boolean override, boolean fallback) { return override == null ? fallback : override; }
}
