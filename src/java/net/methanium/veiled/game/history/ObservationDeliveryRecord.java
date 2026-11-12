package net.methanium.veiled.game.history;

import net.methanium.veiled.game.information.Observation;

public record ObservationDeliveryRecord(ActionExecutionId executionId, long generationFactId,
        Observation observation, boolean terminal) {}
