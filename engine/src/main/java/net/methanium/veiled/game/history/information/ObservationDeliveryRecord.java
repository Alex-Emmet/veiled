package net.methanium.veiled.game.history.information;

import net.methanium.veiled.game.history.action.ActionExecutionId;

import net.methanium.veiled.game.knowledge.information.delivery.Observation;

public record ObservationDeliveryRecord(ActionExecutionId executionId, long generationFactId,
        Observation observation, boolean terminal) implements net.methanium.veiled.game.history.HistoryFact {}
