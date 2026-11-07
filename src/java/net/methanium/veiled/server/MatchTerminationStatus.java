package net.methanium.veiled.server;

import net.methanium.veiled.game.MatchId;

public record MatchTerminationStatus(MatchId matchId, MatchShutdownStage stage,
        int retryFailures, long nextRetryTicks, String lastFailure) {}
