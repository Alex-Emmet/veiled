package net.methanium.veiled.game.schedule;

import java.util.UUID;
import net.methanium.veiled.game.information.Observation;

public record ScheduledObservation(UUID commitmentId, PhaseOccurrence due, Observation observation) implements MatchCommitment {}
