package net.methanium.veiled.game.mechanics.schedule;

import java.util.UUID;

public sealed interface MatchCommitment permits ScheduledObservation, ScheduledDeath {
    UUID commitmentId();
    PhaseOccurrence due();
}
