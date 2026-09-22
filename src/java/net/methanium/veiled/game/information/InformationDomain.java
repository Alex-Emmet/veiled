package net.methanium.veiled.game.information;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.ObservationRequest;

@FunctionalInterface
public interface InformationDomain {
    InformationValue sample(GameSession session, ObservationRequest request);
}
