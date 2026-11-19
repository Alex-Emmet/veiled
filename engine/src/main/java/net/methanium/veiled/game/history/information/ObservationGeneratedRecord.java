package net.methanium.veiled.game.history.information;

import net.methanium.veiled.game.history.action.ActionExecutionId;

import net.methanium.veiled.game.knowledge.information.delivery.Observation;

public record ObservationGeneratedRecord(ActionExecutionId executionId, Observation observation) implements net.methanium.veiled.game.history.HistoryFact {}
