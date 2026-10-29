package net.methanium.veiled.map.cartography;

import java.nio.charset.StandardCharsets;
import java.util.*;
import net.methanium.veiled.map.MapJson;
import net.methanium.veiled.map.validation.*;
import net.methanium.veiled.server.VeiledOperationException;

public final class CartographyValidator {
    public ValidationReport validate(CartographyDefinition book) {
        return validate(book, null, true);
    }

    private ValidationReport validate(CartographyDefinition book, CartographyDefinition previous, boolean publication) {
        List<ValidationIssue> issues = new ArrayList<>();
        if (book == null) return new ValidationReport(issues);
        if (book.pages().isEmpty() || book.pages().size() > CartographyLimits.PAGES)
            error(issues, "pages", "cartography.pages");
        if (book.fallback() == null) error(issues, "settings", "cartography.fallback");
        if (book.palette().size() > 64 || book.palette().entrySet().stream().anyMatch(entry -> !text(entry.getKey(), CartographyLimits.NAME_LENGTH) || entry.getValue() >>> 24 != 255))
            error(issues, "settings", "cartography.palette");
        Set<String> pageIds = new HashSet<>();
        for (int i = 0; i < book.pages().size(); i++) {
            MapPage page = book.pages().get(i);
            String path = "cartography.pages[" + i + "]";
            if (page == null) { error(issues, "pages", path); continue; }
            if (!validId(page.id()) || !pageIds.add(page.id())) error(issues, "id", path + ".id");
            if (!publication && previous != null && previous.page(page.id()) == page) continue;
            MapPage old = previous == null ? null : previous.page(page.id());
            Set<MapElement> unchangedElements = Collections.newSetFromMap(new IdentityHashMap<>());
            if (!publication && old != null && old.drawing() != null && old.width() == page.width() && old.height() == page.height()) unchangedElements.addAll(old.drawing().elements());
            Set<MapHotspot> unchangedHotspots = Collections.newSetFromMap(new IdentityHashMap<>());
            if (!publication && old != null && old.width() == page.width() && old.height() == page.height()) unchangedHotspots.addAll(old.hotspots());
            if (!text(page.displayName(), CartographyLimits.NAME_LENGTH)) error(issues, "name", path + ".displayName");
            if (page.width() < 1 || page.height() < 1 || page.width() > CartographyLimits.PAGE_DIMENSION
                    || page.height() > CartographyLimits.PAGE_DIMENSION) error(issues, "dimensions", path);
            var projection = page.projection();
            if (projection == null) error(issues, "projection", path + ".projection");
            else if (!validProjection(projection)) error(issues, "projection", path + ".projection");
            if (book.automaticPageSelection() && page.worldRegions().isEmpty()) warning(issues, "page_no_regions", path + ".worldRegions");
            if (page.drawing() == null) { error(issues, "drawing", path + ".drawing"); continue; }
            if ((old == null || old.drawing().pixels() != page.drawing().pixels()
                    || old.width() != page.width() || old.height() != page.height())
                    && !page.drawing().pixels().inside(page.width(), page.height())) error(issues, "drawing", path + ".drawing.pixels");
            if (page.drawing().elements().size() > CartographyLimits.ELEMENTS) error(issues, "elements", path + ".drawing.elements");
            Set<String> ids = new HashSet<>();
            for (int j = 0; j < page.drawing().elements().size(); j++) {
                MapElement element = page.drawing().elements().get(j);
                String elementPath = path + ".drawing.elements[" + j + "]";
                boolean valid = unchangedElements.contains(element) || validElement(page, element);
                if (!valid) error(issues, "element", elementPath);
                if (element == null) continue;
                if (!ids.add(element.id())) error(issues, "id", elementPath + ".id");
                if (publication && valid && points(element).stream().anyMatch(point -> !inside(page, point)))
                    warning(issues, "clipped", elementPath);
            }
            if (page.hotspots().size() > CartographyLimits.HOTSPOTS) error(issues, "hotspots", path + ".hotspots");
            for (int j = 0; j < page.hotspots().size(); j++) {
                MapHotspot hotspot = page.hotspots().get(j);
                String hotspotPath = path + ".hotspots[" + j + "]";
                if (!unchangedHotspots.contains(hotspot)
                        && (!validHotspot(hotspot) || hotspot.polygon().stream().anyMatch(point -> !inside(page, point)))) error(issues, "polygon", hotspotPath);
                if (hotspot == null) continue;
                if (!ids.add(hotspot.id())) error(issues, "id", hotspotPath + ".id");
                if (hotspot.action() instanceof MapHotspotAction.OpenPage action) {
                    MapPage target = book.page(action.pageId());
                    if (target == null) error(issues, "link", hotspotPath + ".action.pageId");
                    else {
                        if (!inside(target, action.focus())) error(issues, "focus", hotspotPath + ".action.focus");
                        if (publication && target.hotspots().stream().noneMatch(reverse -> reverse != null && reverse.action() instanceof MapHotspotAction.OpenPage link
                                && Objects.equals(page.id(), link.pageId()))) warning(issues, "reverse", hotspotPath);
                    }
                } else error(issues, "action", hotspotPath + ".action");
            }
            if (page.worldRegions().size() > CartographyLimits.WORLD_REGIONS) error(issues, "regions", path + ".worldRegions");
            for (int j = 0; j < page.worldRegions().size(); j++) {
                MapWorldRegion region = page.worldRegions().get(j);
                String regionPath = path + ".worldRegions[" + j + "]";
                if (!validRegion(region)) error(issues, "region", regionPath);
                if (region == null) continue;
                if (!ids.add(region.id())) error(issues, "id", regionPath + ".id");
                boolean overlap = false;
                search: for (int p = 0; publication && p <= i; p++) {
                    List<MapWorldRegion> others = book.pages().get(p).worldRegions();
                    int end = p == i ? j : others.size();
                    for (int r = 0; r < end; r++) if (others.get(r) != null && region.priority() == others.get(r).priority()
                            && region.overlaps(others.get(r))) {
                        String otherPath = "cartography.pages[" + p + "].worldRegions[" + r + "]";
                        if (issues.stream().noneMatch(issue -> issue.code().equals("cartography.overlap") && issue.path().equals(otherPath))) warning(issues, "overlap", otherPath);
                        overlap = true; break search;
                    }
                }
                if (overlap) warning(issues, "overlap", regionPath);
            }
        }
        if (!pageIds.contains(book.basePageId())) error(issues, "base", "cartography.basePageId");
        else if (publication) {
            Set<String> reachable = reachablePages(book);
            for (int i = 0; i < book.pages().size(); i++) if (!reachable.contains(book.pages().get(i).id()))
                warning(issues, "unreachable", "cartography.pages[" + i + "]");
        }
        if (book.automaticPageSelection() && book.pages().stream().allMatch(page -> page.worldRegions().isEmpty()))
            warning(issues, "no_regions", "cartography.automaticPageSelection");
        if (publication && issues.stream().noneMatch(issue -> issue.severity() == IssueSeverity.ERROR)) {
            if (MapJson.create().toJson(book).getBytes(StandardCharsets.UTF_8).length > CartographyLimits.DOCUMENT_BYTES)
                error(issues, "size", "cartography");
        }
        return new ValidationReport(issues);
    }

    public static boolean validId(String id) {
        return id != null && id.length() <= CartographyLimits.ID_LENGTH && id.matches("[a-zA-Z0-9_-]+");
    }

    public static Set<String> reachablePages(CartographyDefinition book) {
        Set<String> visited = new HashSet<>();
        if (book == null || book.page(book.basePageId()) == null) return visited;
        Deque<String> pending = new ArrayDeque<>();
        pending.add(book.basePageId());
        while (!pending.isEmpty()) {
            String id = pending.remove();
            if (!visited.add(id)) continue;
            MapPage page = book.page(id);
            if (page != null) for (MapHotspot hotspot : page.hotspots())
                if (hotspot != null && hotspot.action() instanceof MapHotspotAction.OpenPage action && action.pageId() != null)
                    pending.add(action.pageId());
        }
        return Set.copyOf(visited);
    }

    public static boolean validPoint(MapPoint point) {
        return point != null && Double.isFinite(point.x()) && Double.isFinite(point.y())
            && Math.abs(point.x()) <= CartographyLimits.PAGE_DIMENSION && Math.abs(point.y()) <= CartographyLimits.PAGE_DIMENSION;
    }

    public static boolean inside(MapPage page, MapPoint point) {
        return page != null && validPoint(point) && point.x() >= 0 && point.y() >= 0 && point.x() <= page.width() && point.y() <= page.height();
    }

    public static boolean validProjection(MapProjection value) {
        if (value == null || !Double.isFinite(value.originX()) || !Double.isFinite(value.originZ())
                || !Double.isFinite(value.offsetX()) || !Double.isFinite(value.offsetY())) return false;
        double norm = Math.max(Math.max(Math.abs(value.scaleX()), Math.abs(value.scaleY())),
            Math.max(Math.abs(value.shearX()), Math.abs(value.shearY())));
        if (!Double.isFinite(norm) || norm < 1e-9 || norm > 1e9) return false;
        double determinant = value.scaleX() / norm * (value.scaleY() / norm) - value.shearX() / norm * (value.shearY() / norm);
        return Double.isFinite(determinant) && Math.abs(determinant) >= 1e-8;
    }

    public static boolean validElement(MapElement element) {
        if (element == null || !validId(element.id())) return false;
        return switch (element) {
            case MapElement.Label label -> validPoint(label.position()) && text(label.text(), CartographyLimits.LABEL_LENGTH)
                && label.style().category() != null && label.style().category().length() <= CartographyLimits.NAME_LENGTH
                && Double.isFinite(label.style().minimumZoom()) && Double.isFinite(label.style().maximumZoom())
                && label.style().minimumZoom() >= 0 && label.style().maximumZoom() >= label.style().minimumZoom() && label.style().maximumZoom() <= 32;
        };
    }

    public static boolean validElement(MapPage page, MapElement element) {
        return validElement(element) && points(element).stream().allMatch(point -> inside(page, point));
    }

    public static List<MapPoint> points(MapElement element) {
        return switch (element) {
            case MapElement.Label label -> List.of(label.position());
        };
    }

    public static boolean validHotspot(MapHotspot value) {
        return value != null && validId(value.id()) && text(value.label(), CartographyLimits.NAME_LENGTH)
            && value.polygon() != null && value.polygon().size() <= CartographyLimits.POLYGON_VERTICES
            && value.polygon().stream().allMatch(CartographyValidator::validPoint) && MapPolygons.valid(value.polygon())
            && value.action() instanceof MapHotspotAction.OpenPage action && validId(action.pageId()) && validPoint(action.focus());
    }

    public static boolean validRegion(MapWorldRegion region) {
        return region != null && validId(region.id()) && text(region.name(), CartographyLimits.NAME_LENGTH) && region.minX() < region.maxX()
            && region.minY() < region.maxY() && region.minZ() < region.maxZ()
            && (region.footprint().isEmpty() || region.footprint().size() <= CartographyLimits.POLYGON_VERTICES
                && region.footprint().stream().allMatch(p -> Double.isFinite(p.x()) && Double.isFinite(p.y())
                    && p.x() >= region.minX() && p.x() <= region.maxX() && p.y() >= region.minZ() && p.y() <= region.maxZ())
                && MapPolygons.valid(region.footprint()) && MapPolygons.orthogonal(region.footprint()));
    }

    public static void requireValid(CartographyDefinition book) {
        var report = new CartographyValidator().validate(book);
        if (!report.valid()) throw VeiledOperationException.validation("error.veiled.map.publish_blocked", report.issues());
    }

    public static void requireValidMutation(CartographyDefinition previous, CartographyDefinition book) {
        var report = new CartographyValidator().validate(book, previous, false);
        if (!report.valid()) throw VeiledOperationException.validation("error.veiled.map.publish_blocked", report.issues());
        for (var target : book.pages()) {
            var old = previous.page(target.id());
            if (old == null || old.width() == target.width() && old.height() == target.height()) continue;
            for (var source : book.pages()) for (var hotspot : source.hotspots())
                if (hotspot.action() instanceof MapHotspotAction.OpenPage link && target.id().equals(link.pageId()) && !inside(target, link.focus()))
                    throw invalid("focus");
        }
    }

    public static void requireValidProjection(MapProjection projection) {
        if (!validProjection(projection)) throw invalid("projection");
    }

    public static void requireValidElement(MapElement element) {
        if (!validElement(element)) throw invalid("element");
    }

    public static VeiledOperationException invalid(String code) {
        return VeiledOperationException.translated("validation.veiled.cartography." + code);
    }

    private static boolean text(String value, int max) { return value != null && !value.isBlank() && value.length() <= max; }
    private static void error(List<ValidationIssue> issues, String code, String path) {
        if (issues.size() >= 128) issues.removeLast();
        issues.add(new ValidationIssue(IssueSeverity.ERROR, "cartography." + code, path));
    }
    private static void warning(List<ValidationIssue> issues, String code, String path) {
        if (issues.size() < 128) issues.add(new ValidationIssue(IssueSeverity.WARNING, "cartography." + code, path));
    }
}
