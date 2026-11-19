package net.methanium.veiled.hosting.protocol.lan;

public record LanPopulation(int connected, int capacity, int freeGuestSlots) {
    public LanPopulation {
        if (connected < 0 || capacity < 0 || freeGuestSlots < 0) throw new IllegalArgumentException("Negative population");
    }
}
