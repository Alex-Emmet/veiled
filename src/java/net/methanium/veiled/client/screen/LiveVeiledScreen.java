package net.methanium.veiled.client.screen;

public interface LiveVeiledScreen {
    default void refreshFromView(java.util.Set<net.methanium.veiled.client.UiDomain> changes) { refreshFromView(); }
    void refreshFromView();
    default void actionRejected(String action) {}
}
