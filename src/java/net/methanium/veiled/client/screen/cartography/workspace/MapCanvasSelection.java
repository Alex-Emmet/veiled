package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.client.screen.cartography.render.MapLabelLayout;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.cartography.ClientEditorOverlays;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries.ObjectKind;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;

import java.util.*;

final class MapCanvasSelection {
    private record Hit(String id, ObjectKind kind) {}
    private ObjectKind kind;

    String id() { return ClientMapEditorState.cartographyWorkspace().object(); }
    void id(String value) { id(value, null); }
    void id(String value, ObjectKind type) {
        kind = type;
        ClientMapEditorState.cartographyWorkspace().object(value);
    }

    ClientEditorOverlays.Pinned labelPin(MapPage page) {
        return pin(page, ObjectKind.LABEL);
    }

    MapElement element(MapPage page) {
        var pin = labelPin(page);
        return pin != null && pin.value() instanceof MapElement element ? element : null;
    }

    MapHotspot hotspot(MapPage page) {
        var pin = pin(page, ObjectKind.HOTSPOT);
        return pin != null && pin.value() instanceof MapHotspot hotspot ? hotspot : null;
    }

    private ClientEditorOverlays.Pinned pin(MapPage page, ObjectKind type) {
        String id = id();
        return page == null || kind != type || !CartographyValidator.validId(id) ? null
            : ClientMapEditorState.pinCartographyObject(page.id(), type, id);
    }

    void select(MapPage page, MapPoint point, double tolerance, boolean cycle) {
        select(page, point, tolerance, cycle, 1);
    }

    void select(MapPage page, MapPoint point, double tolerance, boolean cycle, double scale) {
        var hits = new ArrayList<Hit>();
        var elements = page.drawing().elements();
        for (int i = elements.size() - 1; i >= 0; i--) {
            var element = elements.get(i);
            if (hit(element, point, tolerance, scale)) hits.add(new Hit(element.id(), ObjectKind.LABEL));
        }
        page.hotspots().stream().filter(hotspot -> MapPolygons.contains(hotspot.polygon(), point))
            .sorted(Comparator.comparingInt(MapHotspot::priority).reversed().thenComparing(MapHotspot::id))
            .forEach(hotspot -> hits.add(new Hit(hotspot.id(), ObjectKind.HOTSPOT)));
        if (hits.isEmpty()) {
            id(null);
            return;
        }
        int previous = hits.indexOf(new Hit(id(), kind));
        var next = hits.get(previous < 0 ? 0 : cycle ? (previous + 1) % hits.size() : previous);
        id(next.id(), next.kind());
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
