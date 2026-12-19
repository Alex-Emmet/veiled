package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner.Result;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class RoadAttachmentDiscovery {
    private static final int MARKER_LIMIT = 40_000;

    private final PathAttachmentPolicy policy;
    private final PathSearchContext context;
    private final PathGraphAccess assets;
    private final NavigationGraphAccess graph;
    private final PathExactAnchors exactAnchors;
    private final SpatialRoadPages spatial;
    private final Set<CompiledPathNetwork.Point> markers = new LinkedHashSet<>();

    private RoadInteriorSearch interiors;
    private RoadIndex.Destination destinationIndex;
    private Iterator<CompiledPathNetwork.Point> nearby;
    private List<LocalConnectorSearch.Attachment> pagedAnchors;
    private Set<BlockPos> anchorPortals;
    private PathExactAnchors.Found exact;
    private boolean pagedAnchorChecked, anchorSeedChecked, retentionLimitReached;
    private int examinedMarkers;
    private Set<CompiledPathNetwork.Point> interiorTargets = Set.of();

    RoadAttachmentDiscovery(PathGraphAccess assets, NavigationGraphAccess graph, PathSearchContext context, PathAttachmentPolicy policy) {
        this.policy = policy;
        this.context = context;
        this.assets = assets;
        this.graph = graph;
        exactAnchors = new PathExactAnchors(graph, context, MARKER_LIMIT);
        spatial = new SpatialRoadPages(assets, context.origin(), policy);
    }

    Result initial(PathCatalogue catalogue, RoadIndex.Destination destination, PathWork work) throws IOException {
        destinationIndex = destination;
        if (catalogue == null) return collectInitialEntries(work);

        var pending = exactAnchors.advance(catalogue, work);
        if (pending != null) return pending;
        exact = exactAnchors.take();
        if (exact == null) nearby = catalogue.nearby(context.origin(), policy.horizontal(), policy.vertical());
        return null;
    }

    Result collect(PathWork work) throws IOException {
        if (nearby != null) {
            while (nearby.hasNext() && work.take()) {
                if (!addNearby(nearby.next())) return new Result.ResourceUnavailable();
            }
            return nearby.hasNext() ? new Result.Incomplete() : null;
        }
        var pending = spatial.collect(work, point -> addNearby(point) ? null : new Result.ResourceUnavailable());
        return pending != null ? pending : interiors.scan(work, false);
    }

    List<CompiledPathNetwork.Point> candidates() {
        var all = new LinkedHashSet<>(markers);
        if (interiors != null) {
            var targets = interiors.targets();
            interiorTargets = Set.copyOf(targets);
            all.addAll(targets);
        }
        return List.copyOf(all);
    }

    Vec3 nearbyTargetEdge(PositionTarget target) {
        var from = context.origin();
        if (target.distanceTo(from.x, from.y, from.z) > LocalConnectorSearch.NEARBY_RADIUS) return null;
        var anchor = target.anchor();
        var center = new Vec3(anchor.x(), from.y, anchor.z());
        double distance = from.distanceTo(center);
        if (distance <= target.horizontalRadius()) return null;
        var toward = from.lerp(center, (distance - target.horizontalRadius()) / distance);
        var current = NavigationPageId.containing(from);
        var next = NavigationPageId.containing(toward);
        return current.x() == next.x() && current.z() == next.z() ? null : toward;
    }

    Result collectToward(Vec3 toward, PathWork work) throws IOException {
        var from = context.origin();
        double height = NavigationMovementProfile.WALK_HEIGHT_LIMIT;
        var low = NavigationPageId.containing(new Vec3(Math.min(from.x, toward.x) - 1, from.y - height,
            Math.min(from.z, toward.z) - 1));
        var high = NavigationPageId.containing(new Vec3(Math.max(from.x, toward.x) + 1, from.y + height,
            Math.max(from.z, toward.z) + 1));
        return spatial.collect(work, point -> addNearby(point) ? null : new Result.ResourceUnavailable(),
            page -> page.x() >= low.x() && page.x() <= high.x() && page.y() >= low.y() && page.y() <= high.y()
                && page.z() >= low.z() && page.z() <= high.z());
    }

    List<CompiledPathNetwork.Point> previewMarkers(PositionTarget target) {
        var origin = context.origin();
        return markers.stream()
            .filter(point -> target == null || point.position().distanceToSqr(origin)
                <= LocalConnectorSearch.NEARBY_RADIUS * LocalConnectorSearch.NEARBY_RADIUS)
            .sorted(Comparator.comparingDouble((CompiledPathNetwork.Point point) -> {
                var position = point.position();
                double connector = position.distanceTo(origin);
                return target == null ? connector : connector + target.distanceTo(position.x, position.y, position.z);
            })
                .thenComparing(CompiledPathNetwork.Point::id))
            .limit(policy.batchSize()).toList();
    }

    Result resolveInteriors(List<LocalConnectorSearch.Attachment> entries, PathWork work) throws IOException {
        return interiors == null ? null : interiors.resolve(entries, false, work);
    }

    List<ForwardRoadQuery.InteriorEntry> interiorEntries() { return interiors == null ? List.of() : interiors.entries(); }
    PathExactAnchors.Found exact() { return exact; }
    boolean isMarker(CompiledPathNetwork.Point point) { return exact != null || markers.contains(point); }
    boolean hasInterior(CompiledPathNetwork.Point point) { return interiorTargets.contains(point); }
    int examinedMarkers() { return examinedMarkers; }
    int markers() { return markers.size(); }
    NavigationPageId page() { return spatial.page(); }
    long ordinal() { return spatial.ordinal(); }
    int offset() { return spatial.offset(); }

    long retainedUnits() {
        return 1L + markers.size() + interiorTargets.size() + spatial.retainedUnits() + exactAnchors.retainedUnits()
            + (pagedAnchors == null ? 0 : pagedAnchors.size()) + (interiors == null ? 0 : interiors.retainedUnits());
    }

    private boolean addNearby(CompiledPathNetwork.Point point) {
        examinedMarkers++;
        if (!hasDestinationTail(point.id())) return true;
        if (!policy.contains(context.origin(), point.position()) || markers.contains(point)) return true;
        return markers.size() < MARKER_LIMIT && markers.add(point);
    }

    private boolean hasDestinationTail(java.util.UUID point) {
        return destinationIndex == null || destinationIndex.hints().isEmpty() || destinationIndex.hint(point) != null;
    }

    private Result collectInitialEntries(PathWork work) throws IOException {
        var origin = context.origin();
        var center = NavigationPageId.containing(origin);
        if (!pagedAnchorChecked) {
            if (!anchorSeedChecked) {
                if (!work.take()) return new Result.Incomplete();
                var seed = new NavigationSeedValidator(origin, context.climbing(), context.seedGeometry(), context.boundary(),
                    context.blocked()).to(origin);
                anchorSeedChecked = true;
                if (seed != null) {
                    if (!context.climbing()) pagedAnchors = new ArrayList<>();
                    anchorPortals = Set.copyOf(seed.portals());
                }
            }
            var result = spatial.scan(center, work, point -> readCenterMarker(point, work.checkpoint()));
            if (result != null) return result;
            if (pagedAnchors != null && !pagedAnchors.isEmpty()) {
                var connector = new LocalConnectorSearch.Step.Found(new NavigationRoute(List.of(origin), List.of()), anchorPortals);
                exact = new PathExactAnchors.Found(pagedAnchors, connector);
                pagedAnchors = null;
                anchorPortals = null;
                return null;
            }
            pagedAnchors = null;
            pagedAnchorChecked = true;
        }
        if (interiors == null) interiors = new RoadInteriorSearch(assets, graph, context, destinationIndex, anchorPortals != null);
        var pending = interiors.scanExact(work, anchorPortals != null);
        if (pending != null) return pending;
        if (interiors.hasExact()) {
            pending = interiors.resolve(List.of(), true, work);
            if (pending != null) return pending;
            if (interiors.eligibleExact()) {
                var connector = new LocalConnectorSearch.Step.Found(new NavigationRoute(List.of(origin), List.of()), anchorPortals);
                exact = new PathExactAnchors.Found(List.of(), connector);
                return null;
            }
            interiors.resetResolution();
        }
        anchorPortals = null;
        if (retentionLimitReached) return new Result.ResourceUnavailable();
        spatial.begin(center);
        return null;
    }

    private Result readCenterMarker(CompiledPathNetwork.Point point, Runnable checkpoint) throws IOException {
        if (pagedAnchors != null && point.position().equals(context.origin()) && hasDestinationTail(point.id())) {
            if (pagedAnchors.size() >= MARKER_LIMIT) return new Result.ResourceUnavailable();
            var pending = exactAnchors.load(point, pagedAnchors, checkpoint);
            if (pending != null) return pending;
        }
        if (addNearby(point)) return null;
        if (pagedAnchors == null) return new Result.ResourceUnavailable();
        retentionLimitReached = true;
        return null;
    }

}
