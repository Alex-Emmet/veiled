package net.methanium.veiled.game.mechanics.action.night;

import java.util.UUID;

public interface NightAdmissionState {
    boolean inputsFrozen();
    boolean selectionLocked(UUID playerId);
    boolean immediateSelectionCompleted(UUID abilityInstanceId);
}
