package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import net.methanium.veiled.client.screen.*;

import java.util.List;
import net.minecraft.world.entity.player.Player;

public record MapRenderOptions(boolean showHotspots, boolean showGrid, String selectedId, MapElement preview,
        List<MapPoint> polygon, Player player, List<PixelSpan> gesture, int gridOpacity, boolean declutterLabels,
        MapPlayerMarker marker, MapHotspot highlightedHotspot) {
    public MapRenderOptions { polygon = List.copyOf(polygon); gesture = List.copyOf(gesture); }
    public MapRenderOptions(boolean showHotspots, boolean showGrid, String selectedId, MapElement preview,
            List<MapPoint> polygon, Player player, List<PixelSpan> gesture, int gridOpacity, boolean declutterLabels,
            MapPlayerMarker marker) {
        this(showHotspots, showGrid, selectedId, preview, polygon, player, gesture, gridOpacity, declutterLabels, marker, null);
    }
    public MapRenderOptions(boolean showHotspots, boolean showGrid, String selectedId, MapElement preview,
            List<MapPoint> polygon, Player player, List<PixelSpan> gesture, int gridOpacity, boolean declutterLabels) {
        this(showHotspots, showGrid, selectedId, preview, polygon, player, gesture, gridOpacity, declutterLabels, null);
    }
    public MapRenderOptions(boolean showHotspots, boolean showGrid, String selectedId, MapElement preview,
            List<MapPoint> polygon, Player player, List<PixelSpan> gesture) {
        this(showHotspots, showGrid, selectedId, preview, polygon, player, gesture, 48, false, null);
    }
    public MapRenderOptions(boolean showHotspots, boolean showGrid, String selectedId, MapElement preview,
            List<MapPoint> polygon, Player player, List<PixelSpan> gesture, int gridOpacity) {
        this(showHotspots, showGrid, selectedId, preview, polygon, player, gesture, gridOpacity, false, null);
    }
    public MapRenderOptions(boolean showHotspots, String selectedId, MapElement preview, List<MapPoint> polygon, Player player) {
        this(showHotspots, false, selectedId, preview, polygon, player, List.of(), 48, true, null);
    }
}
