package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.choice.DeferredChoiceService;

public enum DeferredCheckpointPolicy {
    CASCADE, NIGHT_PREPARATION_OUTSIDE_NIGHT_RESOLUTION;
    public DeferredChoiceService.Checkpoint checkpoint(MatchPhase phase) {
        return this == NIGHT_PREPARATION_OUTSIDE_NIGHT_RESOLUTION && phase != MatchPhase.NIGHT_RESOLUTION
            ? DeferredChoiceService.Checkpoint.NIGHT_PREPARATION : DeferredChoiceService.Checkpoint.CASCADE;
    }
}
