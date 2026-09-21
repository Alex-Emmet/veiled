package net.methanium.veiled.game;

@FunctionalInterface
public interface PhaseTransitionListener {
    void transitioned(MatchPhase previous, MatchPhase next, long tick);
}
