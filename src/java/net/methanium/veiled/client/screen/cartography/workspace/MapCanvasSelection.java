package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.client.screen.cartography.render.MapLabelLayout;

import java.util.*;

final class MapCanvasSelection {
    String id() { return net.methanium.veiled.client.editor.ClientMapEditorState.cartographyWorkspace().object(); }
    void id(String value) { net.methanium.veiled.client.editor.ClientMapEditorState.cartographyWorkspace().object(value); }

    MapElement element(MapPage page) {
        return page == null ? null : page.drawing().elements().stream().filter(element -> element.id().equals(id())).findFirst().orElse(null);
    }

    MapHotspot hotspot(MapPage page) {
        return page == null ? null : page.hotspots().stream().filter(hotspot -> hotspot.id().equals(id())).findFirst().orElse(null);
    }

    void select(MapPage page, MapPoint point, double tolerance, boolean cycle) {
        select(page, point, tolerance, cycle, 1);
    }

    void select(MapPage page, MapPoint point, double tolerance, boolean cycle, double scale) {
        var hits = new ArrayList<String>();
        var elements = page.drawing().elements();
        for (int i = elements.size() - 1; i >= 0; i--) if (hit(elements.get(i), point, tolerance, scale)) hits.add(elements.get(i).id());
        page.hotspots().stream().filter(hotspot -> MapPolygons.contains(hotspot.polygon(), point))
            .sorted(Comparator.comparingInt(MapHotspot::priority).reversed().thenComparing(MapHotspot::id))
            .forEach(hotspot -> hits.add(hotspot.id()));
        int previous = hits.indexOf(id());
        id(hits.isEmpty() ? null : hits.get(previous < 0 ? 0 : cycle ? (previous + 1) % hits.size() : previous));
    }

    private static boolean hit(MapElement element, MapPoint p, double tolerance, double scale) {
        var font = net.minecraft.client.Minecraft.getInstance().font;
        double factor = MapLabelLayout.canvasScale(scale);
        return switch (element) {
            case MapElement.Label label -> scale >= label.style().minimumZoom() && scale <= label.style().maximumZoom()
                && p.x() >= label.position().x() - tolerance && p.x() <= label.position().x() + font.width(label.text()) * factor + tolerance
                && p.y() >= label.position().y() - tolerance && p.y() <= label.position().y() + font.lineHeight * factor + tolerance;
        };
    }
}
