package net.methanium.veiled.game.history;

import java.util.UUID;

public record HouseEnteredRecord(int dayRound, long tick, UUID visitor, UUID owner) {}
