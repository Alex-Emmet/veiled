package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.CartographyDefinition;

public interface CartographyViewSource {
    record WorldPosition(double x, double y, double z, float yaw) {}

    CartographyDefinition document();
    String initialPageId();
    String identity();
    WorldPosition worldPosition();
    boolean allowAnnotations();
    boolean available();
    void rememberPage(String pageId);
}
