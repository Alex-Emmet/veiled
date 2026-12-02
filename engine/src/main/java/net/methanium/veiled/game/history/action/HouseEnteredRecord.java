package net.methanium.veiled.game.history.action;

import java.util.UUID;

public record HouseEnteredRecord(int dayRound, long tick, UUID visitor, UUID owner) implements net.methanium.veiled.game.history.HistoryFact {}
