package net.methanium.veiled.infrastructure.world;

public enum WorldState {
    AVAILABLE, UNAVAILABLE, FAILED, PENDING;

    public boolean canPrepare() { return this == AVAILABLE || this == PENDING; }
}
