package net.methanium.veiled.client.screen;

import java.util.List;
import net.methanium.veiled.map.cartography.*;
import net.minecraft.world.entity.player.Player;

public record MapRenderOptions(boolean showHotspots, boolean showGrid, String selectedId, MapElement preview,
        List<MapPoint> polygon, Player player, List<PixelSpan> gesture) {
    public MapRenderOptions { polygon = List.copyOf(polygon); gesture = List.copyOf(gesture); }
    public MapRenderOptions(boolean showHotspots, String selectedId, MapElement preview, List<MapPoint> polygon, Player player) {
        this(showHotspots, false, selectedId, preview, polygon, player, List.of());
    }
}
