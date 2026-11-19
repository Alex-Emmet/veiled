package net.methanium.veiled.game.history.action;

public record AdminDecisionExecution(ActionExecutionId executionId, long acceptedFactId) implements net.methanium.veiled.game.history.HistoryFact {}
