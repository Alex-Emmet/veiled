package net.methanium.veiled.game.mechanics.schedule;

import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;

public record ScheduledObservation(UUID commitmentId, PhaseOccurrence due, Observation observation) implements MatchCommitment {}
