package net.methanium.veiled.game.history;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;

public record FactContext(int round, MatchPhase phase, long tick) {}
