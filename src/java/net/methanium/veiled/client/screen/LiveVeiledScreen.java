package net.methanium.veiled.client.screen;

public interface LiveVeiledScreen {
    void refreshFromView();
    default void actionRejected(String action) {}
}
