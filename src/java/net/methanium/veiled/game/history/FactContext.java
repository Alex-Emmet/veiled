package net.methanium.veiled.game.history;

import net.methanium.veiled.game.MatchPhase;

public record FactContext(int round, MatchPhase phase, long tick) {}
