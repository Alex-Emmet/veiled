package net.methanium.veiled.map.cartography.validation;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.server.runtime.*;

import java.util.*;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import net.methanium.veiled.map.validation.*;
import net.methanium.veiled.map.validation.MapCompilationException;

public final class CartographyValidator {
    public ValidationReport validate(CartographyDefinition book) {
        return validate(book, null, true, null, () -> {});
    }

    private ValidationReport validate(CartographyDefinition book, CartographyDefinition previous, boolean publication,
            List<Integer> changed, Runnable checkpoint) {
        var summary = new ArrayList<ValidationIssue>();
        validate(book, previous, publication, changed, checkpoint, issue -> {
            if (summary.size() == 128) {
                if (issue.severity() == IssueSeverity.WARNING) return;
                summary.removeLast();
            }
            summary.add(issue);
        });
        return new ValidationReport(summary);
    }

    public void validateTo(CartographyDefinition book, Runnable checkpoint, Consumer<ValidationIssue> issues) {
        validate(book, null, true, null, checkpoint, issues);
    }

    private void validate(CartographyDefinition book, CartographyDefinition previous, boolean publication,
            List<Integer> changed, Runnable checkpoint, Consumer<ValidationIssue> issues) {
        if (book == null) return;
        if (book.pages().isEmpty()) error(issues, "pages", "cartography.pages");
        if (book.fallback() == null) error(issues, "settings", "cartography.fallback");
        if (book.palette().size() > 64 || book.palette().entrySet().stream().anyMatch(entry -> !text(entry.getKey(), CartographyLimits.NAME_LENGTH) || entry.getValue() >>> 24 != 255))
            error(issues, "settings", "cartography.palette");
        var links = publication ? indexLinks(book.pages(), checkpoint) : Map.<String, Set<String>>of();
        var overlaps = publication ? new RegionOverlapIndex() : null;
        var warnedOverlaps = publication ? new HashSet<String>() : null;
        var pageIds = changed == null ? new HashSet<String>() : null;
        var ordinals = changed == null ? IntStream.range(0, book.pages().size()).iterator()
            : changed.stream().mapToInt(Integer::intValue).iterator();
        while (ordinals.hasNext()) {
            checkpoint.run();
            int i = ordinals.nextInt();
            MapPage page = book.pages().get(i);
            String path = "cartography.pages[" + i + "]";
            if (page == null) { error(issues, "pages", path); continue; }
            if (!validId(page.id()) || pageIds != null && !pageIds.add(page.id())) error(issues, "id", path + ".id");
            if (!publication && previous != null && previous.page(page.id()) == page) continue;
            MapPage old = previous == null ? null : previous.page(page.id());
            boolean sameBounds = old != null && old.width() == page.width() && old.height() == page.height();
            if (!text(page.displayName(), CartographyLimits.NAME_LENGTH)) error(issues, "name", path + ".displayName");
            if (page.width() < 1 || page.height() < 1 || page.width() > CartographyLimits.PAGE_DIMENSION
                    || page.height() > CartographyLimits.PAGE_DIMENSION) error(issues, "dimensions", path);
            var projection = page.projection();
            if (projection == null) error(issues, "projection", path + ".projection");
            else if (!validProjection(projection)) error(issues, "projection", path + ".projection");
            if (book.automaticPageSelection() && page.worldRegions().isEmpty()) warning(issues, "page_no_regions", path + ".worldRegions");
            if (page.drawing() == null) { error(issues, "drawing", path + ".drawing"); continue; }
            var previousDrawing = sameBounds ? old.drawing() : null;
            var previousPixels = previousDrawing == null ? null : previousDrawing.pixels();
            if (!page.drawing().pixels().inside(page.width(), page.height(), previousPixels)) error(issues, "drawing", path + ".drawing.pixels");
            var elements = page.drawing().elements();
            var oldElements = previousDrawing == null ? null : previousDrawing.elements();
            var unchangedElements = unchangedRows(elements, oldElements);
            var oldHotspots = sameBounds ? old.hotspots() : null;
            var unchangedHotspots = unchangedRows(page.hotspots(), oldHotspots);
            Set<String> ids = new HashSet<>();
            for (int j = 0; j < elements.size(); j++) {
                checkpoint.run();
                MapElement element = elements.get(j);
                String elementPath = path + ".drawing.elements[" + j + "]";
                boolean valid = elements == oldElements || unchangedElements.contains(element) || validElement(page, element);
                if (!valid) error(issues, "element", elementPath);
                if (element == null) continue;
                if (!ids.add(element.id())) error(issues, "id", elementPath + ".id");
                if (publication && valid && points(element).stream().anyMatch(point -> !inside(page, point)))
                    warning(issues, "clipped", elementPath);
            }
            for (int j = 0; j < page.hotspots().size(); j++) {
                checkpoint.run();
                MapHotspot hotspot = page.hotspots().get(j);
                String hotspotPath = path + ".hotspots[" + j + "]";
                if (page.hotspots() != oldHotspots && !unchangedHotspots.contains(hotspot)
                        && (!validHotspot(hotspot) || hotspot.polygon().stream().anyMatch(point -> !inside(page, point)))) error(issues, "polygon", hotspotPath);
                if (hotspot == null) continue;
                if (!ids.add(hotspot.id())) error(issues, "id", hotspotPath + ".id");
                if (hotspot.action() instanceof MapHotspotAction.OpenPage action) {
                    MapPage target = book.page(action.pageId());
                    if (target == null) error(issues, "link", hotspotPath + ".action.pageId");
                    else {
                        if (!inside(target, action.focus())) error(issues, "focus", hotspotPath + ".action.focus");
                        if (publication && (page.id() == null || !links.getOrDefault(action.pageId(), Set.of()).contains(page.id())))
                            warning(issues, "reverse", hotspotPath);
                    }
                } else error(issues, "action", hotspotPath + ".action");
            }
            for (int j = 0; j < page.worldRegions().size(); j++) {
                checkpoint.run();
                MapWorldRegion region = page.worldRegions().get(j);
                String regionPath = path + ".worldRegions[" + j + "]";
                if (!validRegion(region)) error(issues, "region", regionPath);
                if (region == null) continue;
                if (!ids.add(region.id())) error(issues, "id", regionPath + ".id");
                if (overlaps != null) {
                    var other = overlaps.first(region, book.pages());
                    if (other != null) {
                        String otherPath = "cartography.pages[" + other.page() + "].worldRegions[" + other.row() + "]";
                        if (warnedOverlaps.add(otherPath)) warning(issues, "overlap", otherPath);
                        warnedOverlaps.add(regionPath);
                        warning(issues, "overlap", regionPath);
                    }
                    overlaps.add(region, i, j);
                }
            }
        }
        boolean hasBase = pageIds == null ? book.page(book.basePageId()) != null : pageIds.contains(book.basePageId());
        if (!hasBase) error(issues, "base", "cartography.basePageId");
        else if (publication) {
            Set<String> reachable = reachablePages(links, book.basePageId());
            for (int i = 0; i < book.pages().size(); i++) if (!reachable.contains(book.pages().get(i).id()))
                warning(issues, "unreachable", "cartography.pages[" + i + "]");
        }
        if (publication && book.automaticPageSelection() && book.pages().stream().allMatch(page -> page.worldRegions().isEmpty()))
            warning(issues, "no_regions", "cartography.automaticPageSelection");
    }

    public static boolean validId(String id) {
        return id != null && id.length() <= CartographyLimits.ID_LENGTH && id.matches("[a-zA-Z0-9_-]+");
    }

    private static <T> Set<T> unchangedRows(List<T> rows, List<T> previous) {
        if (previous == null || rows == previous) return Collections.emptySet();
        Set<T> retained = Collections.newSetFromMap(new IdentityHashMap<>());
        retained.addAll(previous);
        return retained;
    }

    private static final class RegionOverlapIndex {
        private record Region(int page, int row, int maxX, int minY, int maxY, int minZ, int maxZ) {
            boolean precedes(Region other) {
                return other == null || page < other.page || page == other.page && row < other.row;
            }

            boolean sharesBounds(MapWorldRegion value) {
                return maxX > value.minX() && minY < value.maxY() && maxY > value.minY()
                    && minZ < value.maxZ() && maxZ > value.minZ();
            }
        }

        private final Map<Integer, NavigableMap<Integer, List<Region>>> priorities = new HashMap<>();

        void add(MapWorldRegion region, int page, int row) {
            priorities.computeIfAbsent(region.priority(), ignored -> new TreeMap<>())
                .computeIfAbsent(region.minX(), ignored -> new ArrayList<>())
                .add(new Region(page, row, region.maxX(), region.minY(), region.maxY(), region.minZ(), region.maxZ()));
        }

        Region first(MapWorldRegion region, List<MapPage> pages) {
            var samePriority = priorities.get(region.priority());
            if (samePriority == null) return null;
            Region first = null;
            for (var bucket : samePriority.headMap(region.maxX(), false).values()) {
                for (Region candidate : bucket) {
                    if (candidate.precedes(first) && candidate.sharesBounds(region)
                            && region.overlaps(pages.get(candidate.page()).worldRegions().get(candidate.row()))) first = candidate;
                }
            }
            return first;
        }
    }

    public static Set<String> reachablePages(CartographyDefinition book) {
        if (book == null || book.page(book.basePageId()) == null || book.basePageId() == null) return Set.of();
        return reachablePages(indexLinks(book.pages(), () -> {}), book.basePageId());
    }

    private static Map<String, Set<String>> indexLinks(List<MapPage> pages, Runnable checkpoint) {
        var visited = new HashSet<String>();
        var links = new HashMap<String, Set<String>>();
        for (var page : pages) {
            checkpoint.run();
            if (page == null || !visited.add(page.id())) continue;
            for (var hotspot : page.hotspots()) {
                checkpoint.run();
                if (hotspot != null && hotspot.action() instanceof MapHotspotAction.OpenPage action && action.pageId() != null)
                    links.computeIfAbsent(page.id(), ignored -> new HashSet<>()).add(action.pageId());
            }
        }
        return links;
    }

    private static Set<String> reachablePages(Map<String, Set<String>> links, String base) {
        if (base == null) return Set.of();
        var visited = new HashSet<String>();
        var pending = new ArrayDeque<String>();
        visited.add(base);
        pending.add(base);
        while (!pending.isEmpty()) for (var target : links.getOrDefault(pending.remove(), Set.of())) {
            if (visited.add(target)) pending.add(target);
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
        return value != null && value.valid();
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
        if (!report.valid()) throw new MapCompilationException(report.issues());
    }

    public static void requireValidMutation(CartographyDefinition previous, CartographyDefinition book) {
        requireValidMutation(previous, book, () -> {});
    }

    public static void requireValidMutation(CartographyDefinition previous, CartographyDefinition book, Runnable checkpoint) {
        var changed = previous == null || book == null ? null
            : book.indexedPages().changedOrdinals(previous.indexedPages()).orElse(null);
        var report = new CartographyValidator().validate(book, previous, false, changed, checkpoint);
        if (!report.valid()) throw new MapCompilationException(report.issues());
        if (book == null || previous == null) return;

        var resizedTargets = new HashMap<String, MapPage>();
        var candidates = changed == null ? book.pages() : changed.stream().map(book.pages()::get).toList();
        for (var target : candidates) {
            checkpoint.run();
            var old = previous.page(target.id());
            if (old != null && (old.width() != target.width() || old.height() != target.height()))
                resizedTargets.put(target.id(), target);
        }
        if (resizedTargets.isEmpty()) return;
        for (var source : book.pages()) for (var hotspot : source.hotspots()) {
            checkpoint.run();
            if (hotspot.action() instanceof MapHotspotAction.OpenPage link) {
                var target = resizedTargets.get(link.pageId());
                if (target != null && !inside(target, link.focus())) throw invalid("focus");
            }
        }
    }

    public static void requireValidProjection(MapProjection projection) {
        if (!validProjection(projection)) throw invalid("projection");
    }

    public static void requireValidElement(MapElement element) {
        if (!validElement(element)) throw invalid("element");
    }

    public static MapCompilationException invalid(String code) {
        return new MapCompilationException(new ValidationIssue(IssueSeverity.ERROR, "cartography." + code, ""));
    }

    private static boolean text(String value, int max) { return value != null && !value.isBlank() && value.length() <= max; }
    private static void error(Consumer<ValidationIssue> issues, String code, String path) {
        issues.accept(new ValidationIssue(IssueSeverity.ERROR, "cartography." + code, path));
    }

    private static void warning(Consumer<ValidationIssue> issues, String code, String path) {
        issues.accept(new ValidationIssue(IssueSeverity.WARNING, "cartography." + code, path));
    }
}
