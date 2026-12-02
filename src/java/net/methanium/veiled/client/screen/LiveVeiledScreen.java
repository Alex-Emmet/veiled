package net.methanium.veiled.client.screen;

import net.methanium.veiled.client.session.*;

public interface LiveVeiledScreen {
    default void refreshFromView(java.util.Set<net.methanium.veiled.client.session.UiDomain> changes) { refreshFromView(); }
    void refreshFromView();
    default void actionRejected(String action) {}
}
