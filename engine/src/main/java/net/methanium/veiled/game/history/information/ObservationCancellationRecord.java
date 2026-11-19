package net.methanium.veiled.game.history.information;

import net.methanium.veiled.game.history.action.ActionExecutionId;

import java.util.UUID;

public record ObservationCancellationRecord(ActionExecutionId executionId, long generationFactId, UUID observer) implements net.methanium.veiled.game.history.HistoryFact {}
