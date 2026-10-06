package net.methanium.veiled.config;

import static net.methanium.veiled.config.VeiledTicks.*;

public final class GameConfigs {
    private GameConfigs() {}

    public static GameConfig standard() {
        GameConfigBuilder b = new GameConfigBuilder();
        b.morningTicks = seconds(2);
        b.freeDayTicks = minutesAndSeconds(6, 30);
        b.meetingPositioningTicks = seconds(30);
        b.meetingTicks = minutesAndSeconds(3, 30);
        b.postNominationMinimumTicks = seconds(10);
        b.nominationReturnToSeatsTicks = seconds(20);
        b.voterTurnMinTicks = seconds(2);
        b.voterTurnMaxTicks = seconds(4);
        b.voterTurnStepTicks = 5;
        b.returnHomeTicks = seconds(30);
        b.nightMinimumTicks = seconds(10);
        b.positionCorrectionGraceTicks = 0;
        b.positionPullTicks = seconds(2);
        b.pullStrength = 0.15D;
        b.configuredExecutionSlots = 1;
        b.deadYesVoteLimit = 2;
        b.gameEndTicks = seconds(2);
        b.nominationDelayTicks = seconds(20);
        b.executionPositioningTicks = seconds(5);
        b.executionIntervalTicks = seconds(5);
        b.triggeredPromptTimeoutTicks = seconds(5);
        b.eventSplashTicks = seconds(3);
        b.votingPopupTicks = seconds(1);
        b.actionRejectedPopupTicks = seconds(2);
        b.maxNominationsByPlayer = 3;
        b.maxNominationsOfPlayer = 3;
        b.maxEarlyEndCallsByPlayer = 1;
        b.earlyEndVoteTicks = seconds(5);
        b.defenderVoiceGain = 1.0D;
        b.roleRules = net.methanium.veiled.config.role.CoreRoleRuleSettings.defaults();
        return b.build();
    }
}
