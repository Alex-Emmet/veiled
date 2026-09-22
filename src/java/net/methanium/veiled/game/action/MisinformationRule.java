package net.methanium.veiled.game.action;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.information.InformationValue;

@FunctionalInterface
public interface MisinformationRule {
    InformationValue falseValue(GameSession session, ObservationRequest request);
}
