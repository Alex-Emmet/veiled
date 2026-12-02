package net.methanium.veiled.game.session.lifecycle;

import net.methanium.veiled.game.session.state.*;

@FunctionalInterface
public interface PhaseTransitionListener {
    void transitioned(MatchPhase previous, MatchPhase next, long tick);
}
