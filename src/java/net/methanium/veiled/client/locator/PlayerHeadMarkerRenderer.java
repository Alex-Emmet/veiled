package net.methanium.veiled.client.locator;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.world.waypoints.TrackedWaypoint;

public final class PlayerHeadMarkerRenderer {
    private PlayerHeadMarkerRenderer() {}

    public static boolean render(GuiGraphicsExtractor graphics, TrackedWaypoint waypoint, int x, int y, int size, int color) {
        var connection = Minecraft.getInstance().getConnection();
        var id = waypoint.id().left().orElse(null);
        var player = connection == null || id == null ? null : connection.getPlayerInfo(id);
        if (player == null) return false;
        var skin = player.getSkin();
        // PlayerInfo returns a default skin while its asynchronous lookup is pending.
        if (skin == null || skin.body().equals(DefaultPlayerSkin.get(id).body())) return false;
        graphics.fill(x - 1, y - 1, x + size + 1, y + size + 1, color | 0xFF000000);
        PlayerFaceExtractor.extractRenderState(graphics, skin.body().texturePath(), x, y, size, player.showHat(), false, -1);
        return true;
    }
}
