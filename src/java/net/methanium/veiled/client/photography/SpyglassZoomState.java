package net.methanium.veiled.client.photography;

import net.methanium.veiled.client.*;

import net.minecraft.client.Minecraft;

/** Client-thread zoom state. Each use starts at vanilla magnification. */
public final class SpyglassZoomState {
    private static final SpyglassZoomModel zoom = new SpyglassZoomModel();
    private static boolean scoping;
    private SpyglassZoomState() {}
    public static void tick(Minecraft client) { updateSession(client); }
    public static void reset() { scoping = false; zoom.reset(); }
    private static boolean updateSession(Minecraft client) {
        boolean active = client.player != null && client.level != null && client.getCameraEntity() == client.player
            && client.options.getCameraType().isFirstPerson() && client.player.isScoping();
        if (active != scoping) { zoom.reset(); scoping = active; }
        return active;
    }
    public static boolean scroll(Minecraft client, double amount) {
        if (client.gui.screen() != null || amount == 0 || !Double.isFinite(amount) || !updateSession(client)) return false;
        zoom.scroll(amount);
        return true;
    }
    public static float adjustFov(Minecraft client, float vanillaFov) {
        if (!updateSession(client)) return vanillaFov;
        float magnification = zoom.magnificationRelativeToVanilla();
        if (magnification == 1) return vanillaFov;
        return (float) Math.toDegrees(2 * Math.atan(Math.tan(Math.toRadians(vanillaFov) / 2) / magnification));
    }
}
