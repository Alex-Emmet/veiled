package net.methanium.veiled.game.history;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;

public record PhaseTransitionRecord(MatchPhase previous, MatchPhase next) implements net.methanium.veiled.game.history.HistoryFact {}
