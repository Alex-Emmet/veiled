package net.methanium.veiled.server.match;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.*;

import net.methanium.veiled.game.session.state.MatchId;

public record MatchTerminationStatus(MatchId matchId, MatchShutdownStage stage,
        int retryFailures, long nextRetryTicks, String lastFailure) {}
