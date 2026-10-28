package net.methanium.veiled.map.cartography;

import java.util.*;
import java.util.function.UnaryOperator;

public final class CartographyEdits {
    private CartographyEdits() {}

    public static MapPage requirePage(CartographyDefinition book, String id) {
        MapPage page = book.page(id);
        if (page == null) throw CartographyValidator.invalid("link");
        return page;
    }

    public static CartographyDefinition replacePage(CartographyDefinition book, MapPage replacement) {
        List<MapPage> pages = new ArrayList<>(book.pages());
        int index = pages.indexOf(requirePage(book, replacement.id()));
        pages.set(index, replacement);
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), pages);
    }

    public static CartographyDefinition addPage(CartographyDefinition book, String id, String name) {
        if (book.page(id) != null) throw CartographyValidator.invalid("id");
        MapPage base = requirePage(book, book.basePageId());
        List<MapPage> pages = new ArrayList<>(book.pages());
        pages.add(new MapPage(id, name, base.width(), base.height(), base.projection(), MapDrawing.empty(), List.of(), List.of()));
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), pages);
    }

    public static CartographyDefinition removePage(CartographyDefinition book, String id) {
        requirePage(book, id);
        if (id.equals(book.basePageId()) || book.pages().stream().filter(page -> !page.id().equals(id))
                .flatMap(page -> page.hotspots().stream()).anyMatch(hotspot -> hotspot.action() instanceof MapHotspotAction.OpenPage action
                    && action.pageId().equals(id))) throw CartographyValidator.invalid("incoming");
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(),
            book.pages().stream().filter(page -> !page.id().equals(id)).toList());
    }

    public static MapPage rename(MapPage page, String name) {
        return new MapPage(page.id(), name, page.width(), page.height(), page.projection(), page.drawing(), page.hotspots(), page.worldRegions());
    }

    public static MapPage projection(MapPage page, MapProjection value) {
        return new MapPage(page.id(), page.displayName(), page.width(), page.height(), value, page.drawing(), page.hotspots(), page.worldRegions());
    }

    public static MapPage elements(MapPage page, List<MapElement> elements) {
        return drawing(page, new MapDrawing(page.drawing().pixels(), elements));
    }

    public static MapPage drawing(MapPage page, MapDrawing drawing) {
        return new MapPage(page.id(), page.displayName(), page.width(), page.height(), page.projection(), drawing, page.hotspots(), page.worldRegions());
    }

    public static MapPage hotspots(MapPage page, List<MapHotspot> hotspots) {
        return new MapPage(page.id(), page.displayName(), page.width(), page.height(), page.projection(), page.drawing(), hotspots, page.worldRegions());
    }

    public static MapPage regions(MapPage page, List<MapWorldRegion> regions) {
        return new MapPage(page.id(), page.displayName(), page.width(), page.height(), page.projection(), page.drawing(), page.hotspots(), regions);
    }

    public static MapPage editElement(MapPage page, String id, MapElement value, boolean replace) {
        List<MapElement> elements = new ArrayList<>(page.drawing().elements());
        int index = -1;
        for (int i = 0; i < elements.size(); i++) if (elements.get(i).id().equals(id)) index = i;
        if (replace && index < 0 || !replace && index >= 0) throw CartographyValidator.invalid("id");
        if (value == null) elements.remove(index);
        else if (replace) elements.set(index, value);
        else elements.add(value);
        return elements(page, elements);
    }

    public static MapPage editHotspot(MapPage page, String id, MapHotspot value, boolean replace) {
        List<MapHotspot> hotspots = new ArrayList<>(page.hotspots());
        int index = -1;
        for (int i = 0; i < hotspots.size(); i++) if (hotspots.get(i).id().equals(id)) index = i;
        if (replace && index < 0 || !replace && index >= 0) throw CartographyValidator.invalid("id");
        if (value == null) hotspots.remove(index);
        else if (replace) hotspots.set(index, value);
        else hotspots.add(value);
        return hotspots(page, hotspots);
    }

    public static MapElement move(MapElement element, double dx, double dy) {
        UnaryOperator<MapPoint> move = point -> new MapPoint(point.x() + dx, point.y() + dy);
        return switch (element) {
            case MapElement.Label label -> new MapElement.Label(label.id(), move.apply(label.position()), label.text(), label.color());
        };
    }

    public static MapElement copy(MapElement element) {
        String id = UUID.randomUUID().toString();
        return switch (element) {
            case MapElement.Label label -> new MapElement.Label(id, label.position(), label.text(), label.color());
        };
    }
}
