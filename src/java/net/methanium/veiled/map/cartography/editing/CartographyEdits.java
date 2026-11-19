package net.methanium.veiled.map.cartography.editing;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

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
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), pages, book.palette());
    }

    public static CartographyDefinition addPage(CartographyDefinition book, String id, String name) {
        if (book.page(id) != null) throw CartographyValidator.invalid("id");
        MapPage base = requirePage(book, book.basePageId());
        List<MapPage> pages = new ArrayList<>(book.pages());
        pages.add(new MapPage(id, name, base.width(), base.height(), base.projection(), MapDrawing.empty(), List.of(), List.of()));
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), pages, book.palette());
    }

    public static CartographyDefinition removePage(CartographyDefinition book, String id) {
        requirePage(book, id);
        if (id.equals(book.basePageId()) || book.pages().stream().filter(page -> !page.id().equals(id))
                .flatMap(page -> page.hotspots().stream()).anyMatch(hotspot -> hotspot.action() instanceof MapHotspotAction.OpenPage action
                    && action.pageId().equals(id))) throw CartographyValidator.invalid("incoming");
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(),
            book.pages().stream().filter(page -> !page.id().equals(id)).toList(), book.palette());
    }
    public static CartographyDefinition redirectAndRemovePage(CartographyDefinition book, String id, String destinationId) {
        requirePage(book, id);
        var destination = requirePage(book, destinationId);
        if (id.equals(book.basePageId()) || id.equals(destinationId)) throw CartographyValidator.invalid("incoming");
        var pages = new ArrayList<MapPage>();
        for (var page : book.pages()) {
            if (page.id().equals(id)) continue;
            var hotspots = page.hotspots().stream().map(hotspot -> {
                if (!(hotspot.action() instanceof MapHotspotAction.OpenPage link) || !link.pageId().equals(id)) return hotspot;
                double x = Math.clamp(link.focus().x(), 0, destination.width() - 1);
                double y = Math.clamp(link.focus().y(), 0, destination.height() - 1);
                return new MapHotspot(hotspot.id(), hotspot.label(), hotspot.polygon(), hotspot.priority(),
                    new MapHotspotAction.OpenPage(destinationId, new MapPoint(x, y)));
            }).toList();
            pages.add(new MapPage(page.id(), page.displayName(), page.width(), page.height(), page.projection(), page.drawing(), hotspots, page.worldRegions()));
        }
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), pages, book.palette());
    }
    public static CartographyDefinition movePage(CartographyDefinition book, String id, int index) {
        var pages = new ArrayList<>(book.pages()); var page = requirePage(book, id);
        if (index < 0 || index >= pages.size()) throw CartographyValidator.invalid("pages");
        pages.remove(page); pages.add(index, page);
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), pages, book.palette());
    }
    public static CartographyDefinition duplicatePage(CartographyDefinition book, String sourceId, String id, String name) {
        if (book.page(id) != null) throw CartographyValidator.invalid("id");
        var source = requirePage(book, sourceId);
        var hotspots = source.hotspots().stream().map(h -> {
            var link = (MapHotspotAction.OpenPage) h.action();
            return new MapHotspot(UUID.randomUUID().toString(), h.label(), h.polygon(), h.priority(),
                new MapHotspotAction.OpenPage(link.pageId().equals(sourceId) ? id : link.pageId(), link.focus()));
        }).toList();
        var regions = source.worldRegions().stream().map(r -> new MapWorldRegion(UUID.randomUUID().toString(), r.name(), r.minX(), r.minY(), r.minZ(),
            r.maxX(), r.maxY(), r.maxZ(), r.priority(), r.footprint())).toList();
        var pages = new ArrayList<>(book.pages());
        pages.add(pages.indexOf(source) + 1, new MapPage(id, name, source.width(), source.height(), source.projection(),
            new MapDrawing(source.drawing().pixels(), source.drawing().elements().stream().map(CartographyEdits::copy).toList()), hotspots, regions));
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), pages, book.palette());
    }

    public static MapPage rename(MapPage page, String name) {
        return new MapPage(page.id(), name, page.width(), page.height(), page.projection(), page.drawing(), page.hotspots(), page.worldRegions());
    }

    public static CartographyDefinition resize(CartographyDefinition book, net.methanium.veiled.map.authoring.MapEditorAction.SetPageDimensions action) {
        var page = requirePage(book, action.pageId());
        int width = action.width(), height = action.height();
        if (width < 1 || height < 1 || width > CartographyLimits.PAGE_DIMENSION || height > CartographyLimits.PAGE_DIMENSION)
            throw new IllegalArgumentException("Page dimensions must be between 1 and 8192");
        if (action.mode() == net.methanium.veiled.map.authoring.MapEditorAction.SetPageDimensions.Mode.PRESERVE)
            return replacePage(book, new MapPage(page.id(), page.displayName(), width, height, page.projection(), page.drawing(), page.hotspots(), page.worldRegions()));
        boolean resample = action.mode() == net.methanium.veiled.map.authoring.MapEditorAction.SetPageDimensions.Mode.RESAMPLE;
        double sx = resample ? width / (double) page.width() : 1, sy = resample ? height / (double) page.height() : 1;
        UnaryOperator<MapPoint> point = p -> new MapPoint(p.x() * sx, p.y() * sy);
        var elements = page.drawing().elements().stream().map(element -> {
            var label = (MapElement.Label) element;
            return (MapElement) new MapElement.Label(label.id(), point.apply(label.position()), label.text(), label.color(), label.style());
        }).filter(element -> { var p = ((MapElement.Label) element).position(); return p.x() <= width && p.y() <= height; }).toList();
        var hotspots = page.hotspots().stream().map(h -> new MapHotspot(h.id(), h.label(), h.polygon().stream().map(point).toList(), h.priority(), h.action()))
            .filter(h -> h.polygon().stream().allMatch(p -> p.x() <= width && p.y() <= height)).toList();
        var projection = page.projection();
        if (resample) projection = new MapProjection(projection.originX(), projection.originZ(), projection.offsetX() * sx, projection.offsetY() * sy,
            projection.scaleX() * sx, projection.scaleY() * sy, projection.shearX() * sx, projection.shearY() * sy);
        var resized = new MapPage(page.id(), page.displayName(), width, height, projection,
            new MapDrawing(page.drawing().pixels().resize(width, height, sx, sy), elements), hotspots, page.worldRegions());
        var next = replacePage(book, resized);
        // Arrival points on every referring page must follow the resized destination.
        return new CartographyDefinition(next.basePageId(), next.automaticPageSelection(), next.fallback(), next.pages().stream().map(source -> hotspots(source,
            source.hotspots().stream().map(h -> {
                if (!(h.action() instanceof MapHotspotAction.OpenPage link) || !link.pageId().equals(page.id())) return h;
                var focus = point.apply(link.focus());
                focus = new MapPoint(Math.clamp(focus.x(), 0, width), Math.clamp(focus.y(), 0, height));
                return new MapHotspot(h.id(), h.label(), h.polygon(), h.priority(), new MapHotspotAction.OpenPage(link.pageId(), focus));
            }).toList())).toList(), book.palette());
    }

    public static CartographyDefinition editWindow(CartographyDefinition book, net.methanium.veiled.map.authoring.MapEditorAction.EditPageWindow action) {
        MapPage old = requirePage(book, action.pageId());
        MapPageWindow window = action.window();
        var shiftedProjection = old.projection();
        var projection = new MapProjection(shiftedProjection.originX(), shiftedProjection.originZ(),
            shiftedProjection.offsetX() - window.left(), shiftedProjection.offsetY() - window.top(),
            shiftedProjection.scaleX(), shiftedProjection.scaleY(), shiftedProjection.shearX(), shiftedProjection.shearY());
        List<MapElement> elements = new ArrayList<>();
        for (var element : old.drawing().elements()) {
            var label = (MapElement.Label) element;
            var shifted = new MapElement.Label(label.id(), window.translate(label.position()), label.text(), label.color(), label.style());
            if (!CartographyValidator.inside(new MapPage(old.id(), old.displayName(), window.width(), window.height(), projection,
                    new MapDrawing(old.drawing().pixels().window(window), List.of()), List.of(), old.worldRegions()), shifted.position())) {
                if (action.discardOutside()) continue;
                throw CartographyValidator.invalid("drawing");
            }
            elements.add(shifted);
        }
        MapPage resized = new MapPage(old.id(), old.displayName(), window.width(), window.height(), projection,
            new MapDrawing(old.drawing().pixels().window(window), elements), List.of(), old.worldRegions());
        var result = new ArrayList<MapPage>();
        for (var page : book.pages()) {
            var hotspots = new ArrayList<MapHotspot>();
            for (var hotspot : page.hotspots()) {
                List<MapPoint> polygon = hotspot.polygon();
                if (page.id().equals(old.id())) polygon = polygon.stream().map(window::translate).toList();
                MapHotspotAction hotspotAction = hotspot.action();
                if (hotspotAction instanceof MapHotspotAction.OpenPage link && link.pageId().equals(old.id())) {
                    MapPoint focus = window.translate(link.focus());
                    if (!CartographyValidator.inside(resized, focus)) {
                        if (!action.discardOutside()) throw CartographyValidator.invalid("focus");
                        focus = new MapPoint(Math.clamp(focus.x(), 0, window.width()), Math.clamp(focus.y(), 0, window.height()));
                    }
                    hotspotAction = new MapHotspotAction.OpenPage(link.pageId(), focus);
                }
                boolean validPolygon = page.id().equals(old.id())
                    ? polygon.stream().allMatch(point -> CartographyValidator.inside(resized, point))
                    : polygon.stream().allMatch(CartographyValidator::validPoint);
                if (!validPolygon) {
                    if (action.discardOutside() && page.id().equals(old.id())) continue;
                    throw CartographyValidator.invalid("polygon");
                }
                hotspots.add(new MapHotspot(hotspot.id(), hotspot.label(), polygon, hotspot.priority(), hotspotAction));
            }
            result.add(page.id().equals(old.id())
                ? new MapPage(resized.id(), resized.displayName(), resized.width(), resized.height(), resized.projection(), resized.drawing(), hotspots, old.worldRegions())
                : new MapPage(page.id(), page.displayName(), page.width(), page.height(), page.projection(), page.drawing(), hotspots, page.worldRegions()));
        }
        return new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), result, book.palette());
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

    private static <T> List<T> editById(List<T> source, java.util.function.Function<T, String> idOf,
            String id, T value, boolean replace) {
        var changed = new ArrayList<>(source);
        int index = -1;
        for (int i = 0; i < changed.size(); i++) {
            if (idOf.apply(changed.get(i)).equals(id)) index = i;
        }
        if (replace && index < 0 || !replace && index >= 0) throw CartographyValidator.invalid("id");
        if (value == null) changed.remove(index);
        else if (replace) changed.set(index, value);
        else changed.add(value);
        return changed;
    }

    public static MapPage editElement(MapPage page, String id, MapElement value, boolean replace) {
        return elements(page, editById(page.drawing().elements(), MapElement::id, id, value, replace));
    }

    public static MapPage editHotspot(MapPage page, String id, MapHotspot value, boolean replace) {
        return hotspots(page, editById(page.hotspots(), MapHotspot::id, id, value, replace));
    }

    public static MapElement move(MapElement element, double dx, double dy) {
        UnaryOperator<MapPoint> move = point -> new MapPoint(point.x() + dx, point.y() + dy);
        return switch (element) {
            case MapElement.Label label -> new MapElement.Label(label.id(), move.apply(label.position()), label.text(), label.color(), label.style());
        };
    }

    public static MapElement copy(MapElement element) {
        String id = UUID.randomUUID().toString();
        return switch (element) {
            case MapElement.Label label -> new MapElement.Label(id, label.position(), label.text(), label.color(), label.style());
        };
    }
}
