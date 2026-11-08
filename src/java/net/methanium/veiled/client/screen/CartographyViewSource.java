package net.methanium.veiled.client.screen;

import net.methanium.veiled.map.cartography.CartographyDefinition;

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
