package net.methanium.veiled.client.locator;

import net.methanium.veiled.config.model.LocatorBarMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.waypoints.TrackedWaypoint;

public final class LocatorMarkerRenderer {
    private LocatorMarkerRenderer() {}

    public static int size(TrackedWaypoint waypoint) {
        var state = ClientLocatorBarState.presentation();
        var camera = Minecraft.getInstance().getCameraEntity();
        return state == null || camera == null ? 9 : LocatorMarkerScale.size(
            Math.sqrt(waypoint.distanceSquared(camera)), state.mapDiameter(), state.mode());
    }

    public static void render(GuiGraphicsExtractor graphics, Identifier sprite, int x, int y, int color, TrackedWaypoint waypoint) {
        var state = ClientLocatorBarState.presentation();
        var camera = Minecraft.getInstance().getCameraEntity();
        if (state == null || camera == null || !state.mode().enabled()) return;
        double distance = Math.sqrt(waypoint.distanceSquared(camera));
        if (state.mode() == LocatorBarMode.HEADS) {
            int size = LocatorMarkerScale.size(distance, state.mapDiameter(), LocatorBarMode.HEADS);
            if (PlayerHeadMarkerRenderer.render(graphics, waypoint, x + (9 - size) / 2, y + (9 - size) / 2, size, color)) return;
        }
        int size = LocatorMarkerScale.size(distance, state.mapDiameter(), LocatorBarMode.DOTS);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x + (9 - size) / 2, y + (9 - size) / 2, size, size, color);
    }
}
