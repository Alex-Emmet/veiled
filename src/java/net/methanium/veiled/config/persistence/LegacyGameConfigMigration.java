package net.methanium.veiled.config.persistence;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigBuilder;
import net.methanium.veiled.config.model.GameConfigs;

import com.google.gson.Gson;
import com.google.gson.JsonElement;

public final class LegacyGameConfigMigration {
    private LegacyGameConfigMigration() {}

    private record Timing(long morningTicks, long freeDayTicks, long meetingPositioningTicks,
            long meetingTicks, long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks,
            long returnHomeTicks, long nightMinimumTicks, long positionGraceTicks,
            int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long nightResolutionPromptTicks, long eventSplashTicks) {}

    public static GameConfig fromTiming(Gson gson, JsonElement json) {
        Timing old = gson.fromJson(json, Timing.class);
        GameConfigBuilder b = GameConfigBuilder.from(GameConfigs.standard());
        b.morningTicks = old.morningTicks();
        b.freeDayTicks = old.freeDayTicks();
        b.meetingPositioningTicks = old.meetingPositioningTicks();
        b.meetingTicks = old.meetingTicks();
        b.postNominationMinimumTicks = old.postNominationMinimumTicks();
        b.voterTurnMinTicks = old.voterTurnMinTicks();
        b.voterTurnMaxTicks = old.voterTurnMaxTicks();
        b.voterTurnStepTicks = 5;
        b.returnHomeTicks = old.returnHomeTicks();
        b.nightMinimumTicks = old.nightMinimumTicks();
        b.positionCorrectionGraceTicks = 0;
        b.configuredExecutionSlots = old.configuredExecutionSlots();
        b.deadYesVoteLimit = old.deadYesVoteLimit();
        b.gameEndTicks = old.gameEndTicks();
        b.nominationDelayTicks = old.nominationDelayTicks();
        b.executionPositioningTicks = old.executionPositioningTicks();
        b.executionIntervalTicks = old.executionIntervalTicks();
        b.triggeredPromptTimeoutTicks = old.nightResolutionPromptTicks();
        b.eventSplashTicks = old.eventSplashTicks();
        return b.build();
    }
}
