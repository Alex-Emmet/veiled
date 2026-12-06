package net.methanium.veiled.client.atmosphere.scene.model;

public interface OpticalModelLeases {
    void pin(int model);
    void release(int model);
    boolean rowAvailable();
}
