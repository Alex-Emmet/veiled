package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;

public enum AcousticListeningProfile {
    PARTICIPANT(AcousticConstants.MAX_HEARING_COST), OBSERVER(50);
    private final int maxCost;
    AcousticListeningProfile(int maxCost) { this.maxCost = maxCost; }
    public int maxCost() { return maxCost; }
    public boolean requiresSameNightRoom() { return this == PARTICIPANT; }
    public boolean transmitsThroughPortalPanels() { return this == OBSERVER; }
}
