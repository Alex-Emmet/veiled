package net.methanium.veiled.game.history;

import net.methanium.veiled.game.MatchPhase;

public record PhaseTransitionRecord(MatchPhase previous, MatchPhase next) {}
