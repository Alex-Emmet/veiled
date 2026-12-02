package net.methanium.veiled.game.mechanics.ability.policy;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.choice.DeferredChoiceService;

public enum DeferredCheckpointPolicy {
    CASCADE, NIGHT_PREPARATION_OUTSIDE_NIGHT_RESOLUTION;
    public DeferredChoiceService.Checkpoint checkpoint(MatchPhase phase) {
        return this == NIGHT_PREPARATION_OUTSIDE_NIGHT_RESOLUTION && phase != MatchPhase.NIGHT_RESOLUTION
            ? DeferredChoiceService.Checkpoint.NIGHT_PREPARATION : DeferredChoiceService.Checkpoint.CASCADE;
    }
}
