package net.methanium.veiled.game.schedule;

import java.util.UUID;

public sealed interface MatchCommitment permits ScheduledObservation, ScheduledDeath {
    UUID commitmentId();
    PhaseOccurrence due();
}
