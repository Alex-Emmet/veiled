package net.methanium.veiled.game.information;

import net.methanium.veiled.game.GameSession;

@FunctionalInterface
public interface InformationModifier {
    Observation modify(
        GameSession session,
        Observation observation
    );
}