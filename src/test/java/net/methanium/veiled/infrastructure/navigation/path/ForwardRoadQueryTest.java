package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class ForwardRoadQueryTest {
    private static final PositionRegion REGION = new PositionRegion(3.5, 1, .5, 0, 0, .25);
    private static final DestinationKey DESTINATION = DestinationKey.of(REGION);

    @Test
    void diskFrontierPreservesTheRouteWithTinyResidentAllowances() throws IOException {
        var first = point(0);
        var second = point(1);
        var end = point(2);
        var catalogue = new PathCatalogue(List.of(first, second, end),
            List.of(arc(0, first, second, 1), arc(1, second, end, 1)), List.of(terminal(end)));
        for (int allowance : new int[] {1, 10}) {
            try (var query = new ForwardRoadQuery(catalogue, DESTINATION,
                    List.of(new LocalConnectorSearch.Attachment(first, 0)), Set.of(), allowance, allowance)) {
                assertEquals(ForwardRoadQuery.Step.FOUND, finish(query));
                assertEquals(List.of(new PathPassage.Id(false, 0), new PathPassage.Id(false, 1), new PathPassage.Id(true, 0)), ids(query));
            }
        }
    }

    @Test
    void picksTheLongerConnectorWhenItsDirectedJourneyIsCheaper() throws IOException {
        var nearest = point(0);
        var farther = point(1);
        var end = point(2);
        var wrongWay = point(3);
        var catalogue = new PathCatalogue(List.of(nearest, farther, end, wrongWay),
            List.of(arc(0, nearest, end, 7), arc(1, farther, end, 1), arc(2, end, wrongWay, 1)),
            List.of(terminal(end)));
        var entries = List.of(new LocalConnectorSearch.Attachment(nearest, 0), new LocalConnectorSearch.Attachment(farther, 2));
        try (var query = query(catalogue, entries, Set.of())) {
            assertEquals(ForwardRoadQuery.Step.FOUND, finish(query));
            assertEquals(farther.id(), query.candidate().entry().point().id());
            assertEquals(4, query.candidate().cost());
            assertEquals(List.of(new PathPassage.Id(false, 1), new PathPassage.Id(true, 0)),
                ids(query));
        }

        try (var rejected = query(catalogue, entries, Set.of(new PathPassage.Id(false, 1)))) {
            assertEquals(ForwardRoadQuery.Step.FOUND, finish(rejected));
            assertEquals(nearest.id(), rejected.candidate().entry().point().id());
            assertEquals(8, rejected.candidate().cost());
        }

        try (var reverse = query(catalogue, List.of(new LocalConnectorSearch.Attachment(wrongWay, 0)), Set.of())) {
            assertEquals(ForwardRoadQuery.Step.UNREACHABLE, finish(reverse));
        }
    }

    @Test
    void matchesSimplePathEnumerationAcrossEntryOrderWorkSlicesAndRejectedRoads() throws IOException {
        var a = point(0);
        var b = point(1);
        var c = point(2);
        var d = point(3);
        var catalogue = new PathCatalogue(List.of(a, b, c, d),
            List.of(arc(0, a, b, 2), arc(1, b, a, 2), arc(2, b, c, 2), arc(3, a, d, 7), arc(4, b, d, 2)),
            List.of(terminal(c), terminal(d)));
        var entries = List.of(new LocalConnectorSearch.Attachment(a, 1), new LocalConnectorSearch.Attachment(b, 3));
        for (var rejected : List.of(Set.<PathPassage.Id>of(), Set.of(new PathPassage.Id(false, 4)))) {
            double expected = entries.stream().mapToDouble(entry -> entry.cost()
                + simplePathCost(catalogue, entry.point().id(), rejected, new java.util.HashSet<>())).min().orElseThrow();
            for (var order : List.of(entries, entries.reversed())) {
                for (int slice : new int[] {1, 13}) {
                    try (var query = query(catalogue, order, rejected)) {
                        assertEquals(ForwardRoadQuery.Step.FOUND, finish(query, slice));
                        assertEquals(expected, query.candidate().cost());
                    }
                }
            }
        }
    }

    private static double simplePathCost(PathCatalogue catalogue, UUID point, Set<PathPassage.Id> rejected, Set<UUID> visited) {
        if (!visited.add(point)) return Double.POSITIVE_INFINITY;
        var terminal = catalogue.terminal(point, DESTINATION);
        double best = terminal == null ? Double.POSITIVE_INFINITY : catalogue.terminals().get(terminal).cost();
        for (int id : catalogue.outgoing(point)) {
            if (rejected.contains(new PathPassage.Id(false, id))) continue;
            var arc = catalogue.connections().get(id);
            best = Math.min(best, arc.cost() + simplePathCost(catalogue, arc.toId(), rejected, visited));
        }
        visited.remove(point);
        return best;
    }

    @Test
    void resolvesEqualTotalsByConnectorCostThenStableEntryId() throws IOException {
        var first = point(0);
        var second = point(1);
        var third = point(2);
        var end = point(3);
        var catalogue = new PathCatalogue(List.of(first, second, third, end), List.of(
            arc(0, first, end, 4), arc(1, second, end, 5), arc(2, third, end, 5)),
            List.of(terminal(end)));
        var entries = List.of(new LocalConnectorSearch.Attachment(third, 1),
            new LocalConnectorSearch.Attachment(second, 1), new LocalConnectorSearch.Attachment(first, 2));
        for (var order : List.of(entries, entries.reversed())) {
            try (var query = query(catalogue, order, Set.of())) {
                assertEquals(ForwardRoadQuery.Step.FOUND, finish(query));
                assertEquals(second.id(), query.candidate().entry().point().id());
            }
        }
    }

    @Test
    void waitsForWinningAdjacencyAndItsLastDependencyPage() throws IOException {
        var start = point(0);
        var end = point(3);
        var slow = new RoadIndex.Descriptor(0, null, start.id(), null, DESTINATION, REGION, start.position(),
            end.position(), 7, 1, 1, 0, PathPortalDigest.EMPTY);
        var finish = new RoadIndex.Descriptor(1, null, end.id(), null, DESTINATION, REGION, end.position(),
            end.position(), 0, 0, 0, 0, PathPortalDigest.EMPTY);
        var prefix = IntStream.range(0, RoadIndex.PORTALS_PER_PAGE).mapToObj(x -> new BlockPos(x, 1, 0)).toList();
        var door = new BlockPos(RoadIndex.PORTALS_PER_PAGE, 1, 0);
        var portals = new ArrayList<>(prefix);
        portals.add(door);
        var shortcut = road(2, start, end.id(), end.position(), 3, portals);

        var expensive = new ArrayList<RoadIndex.Descriptor>();
        for (int i = 0; i < RoadIndex.RECORDS_PER_PAGE; i++) {
            expensive.add(road(i + 3, start, new UUID(2, i), end.position(), 8, List.of()));
        }
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        pages.put(new RoadAssetKey.Approach(start.id(), DESTINATION), new RoadIndex.Approach(slow));
        pages.put(new RoadAssetKey.Approach(end.id(), DESTINATION), new RoadIndex.Approach(finish));
        pages.put(new RoadAssetKey.Outgoing(start.id(), 0), new RoadIndex.Outgoing(expensive, true));
        pages.put(new RoadAssetKey.Outgoing(end.id(), 0), new RoadIndex.Absent());
        pages.put(new RoadAssetKey.Dependencies(shortcut.id(), 0), new RoadIndex.Dependencies(prefix, true));

        var laterAdjacency = new RoadAssetKey.Outgoing(start.id(), 1);
        var laterDependency = new RoadAssetKey.Dependencies(shortcut.id(), 1);
        var assets = new PagedRoadTestAssets(pages);
        var entries = List.of(new LocalConnectorSearch.Attachment(start, 0));
        try (var blocked = new ForwardRoadQuery(null, assets, DESTINATION, entries, Set.of(), Set.of(door), 8, 8)) {
            assertEquals(ForwardRoadQuery.Step.MISSING, finish(blocked, 1));
            assertEquals(laterAdjacency, blocked.awaiting());
            assertEquals(0, assets.activeLeases());

            pages.put(laterAdjacency, new RoadIndex.Outgoing(List.of(shortcut), false));
            assertEquals(ForwardRoadQuery.Step.MISSING, finish(blocked, 1));
            assertEquals(laterDependency, blocked.awaiting());
            assertEquals(0, assets.activeLeases());

            pages.put(laterDependency, new RoadIndex.Dependencies(List.of(door), false));
            assertEquals(ForwardRoadQuery.Step.FOUND, finish(blocked, 1));
            assertEquals(List.of(new PathPassage.Id(true, slow.id())),
                ids(blocked));
            assertEquals(7, blocked.candidate().cost());
        }

        for (int slice : List.of(1, 17, 512)) {
            try (var allowed = new ForwardRoadQuery(null, assets, DESTINATION, entries, Set.of(), Set.of(), 8, 8)) {
                assertEquals(ForwardRoadQuery.Step.FOUND, finish(allowed, slice));
                assertEquals(List.of(new PathPassage.Id(false, shortcut.id()), new PathPassage.Id(true, finish.id())),
                    ids(allowed));
                assertEquals(3, allowed.candidate().cost());
                assertEquals(0, assets.activeLeases());
            }
        }
    }

    @Test
    void lowerBoundsCutPageReadsInBranchingNetworkAndKeepTheLockedDoorDetour() throws IOException {
        var start = point(0);
        var end = point(3);
        var door = new BlockPos(2, 1, 0);
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        var marker = new RoadIndex.Destination(REGION, branchingNetwork(pages, door));
        var entries = List.of(new LocalConnectorSearch.Attachment(start, 0));

        var cold = new PagedRoadTestAssets(Map.of());
        try (var hinted = new ForwardRoadQuery(null, cold, DESTINATION, entries, List.of(), Set.of(), Set.of(), 8, 8, marker)) {
            assertEquals(ForwardRoadQuery.Step.MISSING, finish(hinted, 512));
            assertEquals(List.of(new RoadAssetKey.Outgoing(start.id(), 0), new RoadAssetKey.Approach(end.id(), DESTINATION)),
                List.copyOf(hinted.requestedPages()));
        }

        for (var locked : List.of(false, true)) {
            var blocked = locked ? Set.of(door) : Set.<BlockPos>of();
            var baseline = new PagedRoadTestAssets(pages);
            var compiled = new PagedRoadTestAssets(pages);
            var geometric = new PagedRoadTestAssets(pages);
            try (var unhinted = new ForwardRoadQuery(null, baseline, DESTINATION, entries, Set.of(), blocked, 8, 8);
                    var hinted = new ForwardRoadQuery(null, compiled, DESTINATION, entries, List.of(), Set.of(), blocked, 8, 8, marker);
                    var byGeometry = new ForwardRoadQuery(null, geometric, DESTINATION, entries, List.of(), Set.of(), blocked,
                        8, 8, new RoadIndex.Destination(), REGION.target())) {
                assertEquals(ForwardRoadQuery.Step.FOUND, finish(unhinted, 512));
                assertEquals(ForwardRoadQuery.Step.FOUND, finish(hinted, 512));
                assertEquals(ForwardRoadQuery.Step.FOUND, finish(byGeometry, 512));
                assertEquals(locked ? 4 : 3, hinted.candidate().cost());
                assertEquals(unhinted.candidate().cost(), hinted.candidate().cost());
                assertEquals(unhinted.candidate().cost(), byGeometry.candidate().cost());
                assertEquals(ids(unhinted), ids(hinted));
                assertEquals(ids(unhinted), ids(byGeometry));
                assertTrue(4 * compiled.reads() < baseline.reads());
                assertTrue(4 * geometric.reads() < baseline.reads());
            }
        }
    }

    @Test
    void pagedPolicyHintsDirectTheFallbackSearchLikeInlineHints() throws IOException {
        var start = point(0);
        var door = new BlockPos(2, 1, 0);
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        var hints = branchingNetwork(pages, door);
        long policyPages = 2;
        var buckets = List.of(new ArrayList<RoadIndex.DestinationHint>(), new ArrayList<RoadIndex.DestinationHint>());
        for (var hint : hints) buckets.get((int) RoadIndex.policyPage(hint.point(), policyPages)).add(hint);
        for (int page = 0; page < policyPages; page++)
            pages.put(new RoadAssetKey.Policy(DESTINATION, page), new RoadIndex.Policy(policyPages, buckets.get(page)));
        var inline = new RoadIndex.Destination(REGION, hints);
        var paged = new RoadIndex.Destination(REGION, List.of(), policyPages);
        var entries = List.of(new LocalConnectorSearch.Attachment(start, 0));

        // Empty inline hints must not read as a missing index when policy pages exist.
        var cold = new PagedRoadTestAssets(new HashMap<>());
        try (var query = new ForwardRoadQuery(null, cold, DESTINATION, entries, List.of(), Set.of(), Set.of(), 8, 8, paged)) {
            assertEquals(ForwardRoadQuery.Step.MISSING, finish(query, 512));
            var policy = new RoadAssetKey.Policy(DESTINATION, RoadIndex.policyPage(start.id(), policyPages));
            assertEquals(policy, query.awaiting());
            assertEquals(List.of(policy), List.copyOf(query.requestedPages()));
        }

        for (var locked : List.of(false, true)) {
            var blocked = locked ? Set.of(door) : Set.<BlockPos>of();
            var baseline = new PagedRoadTestAssets(pages);
            var byInline = new PagedRoadTestAssets(pages);
            var byPolicy = new PagedRoadTestAssets(pages);
            try (var unhinted = new ForwardRoadQuery(null, baseline, DESTINATION, entries, Set.of(), blocked, 8, 8);
                    var hinted = new ForwardRoadQuery(null, byInline, DESTINATION, entries, List.of(), Set.of(), blocked, 8, 8, inline);
                    var policy = new ForwardRoadQuery(null, byPolicy, DESTINATION, entries, List.of(), Set.of(), blocked, 8, 8, paged)) {
                assertEquals(ForwardRoadQuery.Step.FOUND, finish(unhinted, 512));
                assertEquals(ForwardRoadQuery.Step.FOUND, finish(hinted, 512));
                assertEquals(ForwardRoadQuery.Step.FOUND, finish(policy, 512));
                assertEquals(unhinted.candidate().cost(), policy.candidate().cost());
                assertEquals(ids(unhinted), ids(policy));
                assertEquals(ids(hinted), ids(policy));
                assertTrue(4 * byPolicy.reads() < baseline.reads());
                assertTrue(byPolicy.reads() <= byInline.reads() + policyPages);
                assertEquals(0, byPolicy.activeLeases());
            }
        }
    }

    private static List<RoadIndex.DestinationHint> branchingNetwork(Map<RoadAssetKey, RoadIndex.Page> pages, BlockPos door) {
        var start = point(0);
        var alternate = point(1);
        var end = point(3);
        var shortcut = road(1, start, end.id(), end.position(), 3, List.of(door));
        var detour = road(2, start, alternate.id(), alternate.position(), 1, List.of());
        var onward = road(3, alternate, end.id(), end.position(), 3, List.of());
        var finish = approach(4, end, end, 0);
        pages.put(new RoadAssetKey.Approach(start.id(), DESTINATION), new RoadIndex.Absent());
        pages.put(new RoadAssetKey.Approach(alternate.id(), DESTINATION), new RoadIndex.Absent());
        pages.put(new RoadAssetKey.Outgoing(alternate.id(), 0), new RoadIndex.Outgoing(List.of(onward), false));
        pages.put(new RoadAssetKey.Approach(end.id(), DESTINATION), new RoadIndex.Approach(finish));
        pages.put(new RoadAssetKey.Outgoing(end.id(), 0), new RoadIndex.Absent());
        pages.put(new RoadAssetKey.Dependencies(shortcut.id(), 0), new RoadIndex.Dependencies(List.of(door), false));
        var roads = new ArrayList<>(List.of(shortcut, detour));
        var hints = new ArrayList<>(List.of(new RoadIndex.DestinationHint(start.id(), 3, shortcut.id(), false, end.id(), 0),
            new RoadIndex.DestinationHint(alternate.id(), 3, onward.id(), false, end.id(), 0),
            new RoadIndex.DestinationHint(end.id(), 0, finish.id(), true, null, -1)));
        for (int i = 10; i < 74; i++) {
            var id = new UUID(0, i);
            var position = start.position().add(-1, 0, 0);
            var branch = new CompiledPathNetwork.Point(id, position, new NavigationNodeRef(NavigationPageId.containing(position), 0));
            var terminal = approach(100 + i, branch, end, 20);
            roads.add(road(i, start, id, branch.position(), 1, List.of()));
            hints.add(new RoadIndex.DestinationHint(id, 20, terminal.id(), true, null, -1));
            pages.put(new RoadAssetKey.Approach(id, DESTINATION), new RoadIndex.Approach(terminal));
            pages.put(new RoadAssetKey.Outgoing(id, 0), new RoadIndex.Absent());
        }
        pages.put(new RoadAssetKey.Outgoing(start.id(), 0), new RoadIndex.Outgoing(roads, false));
        hints.sort(Comparator.comparing(RoadIndex.DestinationHint::point));
        return hints;
    }

    @Test
    void aPortalBeforeAndAfterAnInteriorStartStillBlocksTheSuffix() throws IOException {
        var start = point(0);
        var end = point(3);
        var portal = new BlockPos(1, 1, 0);
        var route = new RoadIndex.Descriptor(0, new UUID(1, 0), start.id(), end.id(), null, null,
            start.position(), end.position(), 5, 5, 1, 1, PathPortalDigest.ofPositions(Set.of(portal)));
        var key = new RoadAssetKey.Dependencies(route.id(), 0);
        var assets = new PagedRoadTestAssets(Map.of(key, new RoadIndex.Dependencies(List.of(portal), false, List.of(3L))));
        var dependencies = new RoadDependencies(assets, Set.of(portal));

        assertEquals(PathPassage.Availability.BLOCKED, dependencies.check(route, 2, new PathWork(1)));
        assertEquals(PathPassage.Availability.ALLOWED, dependencies.check(route, 4, new PathWork(1)));
        assertEquals(0, assets.activeLeases());
    }

    private static List<PathPassage.Id> ids(ForwardRoadQuery query) throws IOException {
        var passages = query.candidate().itinerary();
        var ids = new ArrayList<PathPassage.Id>();
        for (int i = 0; i < passages.size(); i++) ids.add(passages.get(i).id());
        return ids;
    }

    private static RoadIndex.Descriptor road(long id, CompiledPathNetwork.Point from, UUID toId, Vec3 to, double cost,
            List<BlockPos> portals) {
        return new RoadIndex.Descriptor(id, new UUID(1, id), from.id(), toId, null, null, from.position(), to, cost, 1, 1,
            portals.size(), PathPortalDigest.ofPositions(Set.copyOf(portals)));
    }

    private static RoadIndex.Descriptor approach(long id, CompiledPathNetwork.Point from, CompiledPathNetwork.Point end, double cost) {
        int pieces = cost == 0 ? 0 : 1;
        return new RoadIndex.Descriptor(id, null, from.id(), null, DESTINATION, REGION, from.position(), end.position(), cost,
            pieces, pieces, 0, PathPortalDigest.EMPTY);
    }

    private static ForwardRoadQuery query(PathCatalogue catalogue, List<LocalConnectorSearch.Attachment> entries,
            Set<PathPassage.Id> rejected) {
        return new ForwardRoadQuery(catalogue, DESTINATION, entries, rejected, 8, 8);
    }

    private static ForwardRoadQuery.Step finish(ForwardRoadQuery query) throws IOException {
        return finish(query, 1);
    }

    private static ForwardRoadQuery.Step finish(ForwardRoadQuery query, int slice) throws IOException {
        for (int stepCount = 0; stepCount < 1000; stepCount++) {
            var step = query.advance(new PathWork(slice));
            if (step != ForwardRoadQuery.Step.INCOMPLETE) return step;
        }
        throw new AssertionError("Forward query did not settle");
    }

    private static CompiledPathNetwork.Point point(int id) {
        var position = new Vec3(id + .5, 1, .5);
        return new CompiledPathNetwork.Point(new UUID(0, id), position,
            new NavigationNodeRef(NavigationPageId.containing(position), id));
    }

    private static PathCatalogue.Connection arc(int id, CompiledPathNetwork.Point from, CompiledPathNetwork.Point to, double cost) {
        return new PathCatalogue.Connection(new UUID(1, id), from.id(), to.id(), cost, 1, 1);
    }

    private static PathCatalogue.Terminal terminal(CompiledPathNetwork.Point point) {
        var endpoint = new Vec3(3.5, 1, .5);
        int pieces = point.position().equals(endpoint) ? 0 : 1;
        return new PathCatalogue.Terminal(point.id(), DESTINATION, REGION, endpoint,
            endpoint.distanceTo(point.position()), pieces, pieces);
    }
}
