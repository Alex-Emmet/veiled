package net.methanium.veiled.client.screen;

import java.util.List;
import net.methanium.veiled.network.view.MapEditorAreaView;

record MapOverviewProjection(double centerX, double centerZ, double scale, UiRect bounds) {
    static MapOverviewProjection fit(MapEditorAreaView area, List<MapEditorScreen.Choice> choices, UiRect bounds) {
        double minX = area == null ? Double.POSITIVE_INFINITY : area.centerX() - area.radius();
        double maxX = area == null ? Double.NEGATIVE_INFINITY : area.centerX() + area.radius();
        double minZ = area == null ? Double.POSITIVE_INFINITY : area.centerZ() - area.radius();
        double maxZ = area == null ? Double.NEGATIVE_INFINITY : area.centerZ() + area.radius();
        for (var choice : choices) {
            var region = choice.region();
            if (region == null) continue;
            minX = Math.min(minX, region.x() - region.radius());
            maxX = Math.max(maxX, region.x() + region.radius());
            minZ = Math.min(minZ, region.z() - region.radius());
            maxZ = Math.max(maxZ, region.z() + region.radius());
        }
        if (!Double.isFinite(minX)) return new MapOverviewProjection(0, 0, 1, bounds);
        double scale = Math.min(Math.max(1, bounds.width() - 40) / Math.max(1, maxX - minX),
            Math.max(1, bounds.height() - 40) / Math.max(1, maxZ - minZ));
        return new MapOverviewProjection((minX + maxX) / 2, (minZ + maxZ) / 2, scale, bounds);
    }

    DiagramPoint project(double x, double z) {
        return new DiagramPoint((bounds.left() + bounds.right()) / 2.0 + (x - centerX) * scale,
            (bounds.top() + bounds.bottom()) / 2.0 + (z - centerZ) * scale);
    }
}
