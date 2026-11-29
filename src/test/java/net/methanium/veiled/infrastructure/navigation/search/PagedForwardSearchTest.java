package net.methanium.veiled.infrastructure.navigation.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageCache;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PagedForwardSearchTest {
    private static final Runnable CHECKPOINT = () -> {};
    private static final Vec3 START = new Vec3(2, 1, 2);
    private static final BlockPos DOOR = new BlockPos(54, 1, 2);
    private static final NavigationSeedGeometry SEED = seedAt(START);

    @Test
    void makesProgressPastAMissingPageWithoutAcceptingAnExpensiveGoal(@TempDir Path scratch) throws Exception {
        var target = START.add(8, 0, 0);
        var course = new Course(target);
        var start = course.node(START, NavigationNodeKind.GROUND);
        var shortcut = course.node(START.add(4, 0, 0), NavigationNodeKind.GROUND);
        var detour = course.node(START.add(4, 0, 4), NavigationNodeKind.GROUND);
        var goal = course.node(target, NavigationNodeKind.GROUND);
        course.link(start, shortcut, TraversalType.WALK);
        course.link(start, detour, TraversalType.WALK);
        course.link(shortcut, goal, TraversalType.WALK);
        course.link(detour, goal, TraversalType.WALK);
        var shortPage = Key.adjacency(shortcut, ShardedNavigationPage.Kind.OUTGOING, 0);
        var detourPage = Key.adjacency(detour, ShardedNavigationPage.Kind.OUTGOING, 0);

        try (var artifact = course.open(scratch); var graph = new Remote(artifact)) {
            graph.load(Set.of(Key.nodes(start.page(), 0), Key.nodes(shortcut.page(), 0), Key.nodes(detour.page(), 0),
                Key.nodes(goal.page(), 0), Key.adjacency(start, ShardedNavigationPage.Kind.OUTGOING, 0)));
            var search = new PagedForwardSearch(graph, region(target).target(), START, start, START, null,
                NavigationObstacles.EMPTY, null, Set.of());
            var first = assertInstanceOf(PagedRouteResult.Searching.class, search.advance(64, null));
            assertEquals(List.of(shortPage, detourPage), List.copyOf(
                assertInstanceOf(NavigationSearchResult.AwaitingPages.class, first.state()).pages()));

            graph.load(Set.of(detourPage));
            var crossing = assertInstanceOf(PagedRouteResult.Searching.class, search.advance(64, null));
            assertEquals(Set.of(shortPage), assertInstanceOf(NavigationSearchResult.AwaitingPages.class, crossing.state()).pages());

            graph.load(Set.of(shortPage));
            var result = assertInstanceOf(PagedRouteResult.Ready.class, search.advance(64, null));
            assertEquals(List.of(START, START.add(4, 0, 0), target), result.window().route().waypoints());
        }
    }

    @Test
    void coldMultiFloorRouteAvoidsIncomingTransfersAndPreservesLockedDoorDetour(@TempDir Path scratch) throws Exception {
        var course = new Course(24);
        try (var artifact = course.open(scratch)) {
            for (var blocked : List.of(Set.<BlockPos>of(), Set.of(DOOR))) {
                var reverse = measure(artifact, course.goal, blocked, false);
                var forward = measure(artifact, course.goal, blocked, true);

                assertEquals(reverse.route(), forward.route());
                assertTrue(forward.route().segments().containsAll(List.of(TraversalType.CLIMB, TraversalType.JUMP)));
                assertEquals(!blocked.isEmpty(), forward.route().waypoints().stream().anyMatch(p -> p.z == 10));
                assertEquals(0, forward.incoming());
                assertTrue(forward.rounds() < reverse.rounds(),
                    "Forward rounds " + forward.rounds() + ", reverse rounds " + reverse.rounds());
                assertTrue(forward.bytes() < reverse.bytes());
                System.out.printf("multi-floor blocked=%s reverseRounds=%d forwardRounds=%d reverseBytes=%d forwardBytes=%d%n",
                    !blocked.isEmpty(), reverse.rounds(), forward.rounds(), reverse.bytes(), forward.bytes());
            }
        }
    }

    @Test
    void carriesAForwardRouteAcrossWindowBoundaries(@TempDir Path scratch) throws Exception {
        var course = new Course(285);
        try (var artifact = course.open(scratch); var graph = new Remote(artifact, true);
                var planner = new PagedNavigationPlanner(graph, region(course.goal), START, false, SEED, null, Set.of(DOOR))) {
            var forward = measure(artifact, course.goal, Set.of(DOOR), true);
            assertTrue(forward.windows() > 1);
            assertEquals(course.goal, forward.route().waypoints().getLast());
            assertEquals(0, forward.incoming());
            var prepared = measure(graph, planner, true);
            assertEquals(forward.windows(), prepared.windows());
            assertEquals(forward.route(), prepared.route());
        }
    }

    @Test
    void preloadedGraphRepairsAfterMovementAndDoorChangesWithFewerLookups(@TempDir Path scratch) throws Exception {
        var course = new Course(24);
        var goal = region(course.goal);
        var moved = START.add(4, 0, 0);
        var movedAgain = START.add(12, 0, 0);
        try (var artifact = course.open(scratch); var local = new Remote(artifact, true); var fresh = new Remote(artifact, true);
                var planner = new PagedNavigationPlanner(local, goal, START, false, SEED, null, Set.of());
                var baseline = new PagedNavigationPlanner(fresh, goal, moved, false, seedAt(moved), null, Set.of())) {
            var cold = measure(artifact, course.goal, Set.of(), true);
            var warm = measure(local, planner);
            assertEquals(cold.route(), warm.route());
            assertEquals(0, warm.rounds());
            long lookupsBeforePreparation = local.lookups;
            long preparationStarted = System.nanoTime();
            boolean prepared = false;
            for (int slice = 0; slice < 100 && !prepared; slice++) prepared = planner.prepareReverse(64);
            assertTrue(prepared);
            long preparationLookups = local.lookups - lookupsBeforePreparation;
            double preparationMs = (System.nanoTime() - preparationStarted) / 1_000_000.0;

            planner.moveStart(moved, false, seedAt(moved));
            var seeded = measure(local, planner);
            var rebuilt = measure(fresh, baseline);
            assertEquals(moved, seeded.route().waypoints().getFirst());
            assertEquals(rebuilt.route(), seeded.route());
            assertTrue(seeded.lookups() < rebuilt.lookups(),
                "Reused " + seeded.lookups() + ", rebuilt " + rebuilt.lookups());
            assertTrue(seeded.route().waypoints().stream().noneMatch(point -> point.z == 10));

            planner.access(Set.of(DOOR));
            planner.moveStart(movedAgain, false, seedAt(movedAgain));
            var repaired = measure(local, planner);
            assertEquals(movedAgain, repaired.route().waypoints().getFirst());
            assertEquals(course.goal, repaired.route().waypoints().getLast());
            assertTrue(repaired.route().waypoints().stream().anyMatch(point -> point.z == 10));
            assertEquals(0, repaired.rounds());

            planner.access(Set.of());
            var reopened = measure(local, planner);
            assertTrue(reopened.route().waypoints().stream().noneMatch(point -> point.z == 10));
            System.out.printf("client-repair coldRounds=%d preloadedRounds=%d coldMs=%.3f preloadedMs=%.3f "
                    + "preparationLookups=%d preparationMs=%.3f rebuiltLookups=%d movedLookups=%d "
                    + "rebuiltMs=%.3f movedMs=%.3f lockLookups=%d lockMs=%.3f%n",
                cold.rounds(), warm.rounds(), cold.milliseconds(), warm.milliseconds(), preparationLookups, preparationMs, rebuilt.lookups(),
                seeded.lookups(), rebuilt.milliseconds(), seeded.milliseconds(), repaired.lookups(), repaired.milliseconds());
        }
    }

    @Test
    void movesTheStartWhileTheFirstRouteIsStillSearching(@TempDir Path scratch) throws Exception {
        var course = new Course(24);
        var next = START.add(8, 0, 0);
        try (var artifact = course.open(scratch); var graph = new Remote(artifact, true);
                var planner = new PagedNavigationPlanner(graph, region(course.goal), START, false, SEED, null, Set.of())) {
            var partial = assertInstanceOf(PagedRouteResult.Searching.class, planner.searchWindows(1, null));
            assertInstanceOf(NavigationSearchResult.Incomplete.class, partial.state());
            planner.moveStart(next, false, seedAt(next));
            var repaired = measure(graph, planner);
            assertEquals(next, repaired.route().waypoints().getFirst());
            assertEquals(course.goal, repaired.route().waypoints().getLast());
        }
    }

    private static NavigationSeedGeometry seedAt(Vec3 position) {
        var floor = new AABB(position.x - 2, 0, position.z - 2, position.x + 2, 1, position.z + 2);
        return new NavigationSeedGeometry(new NavigationObstacles(List.of(floor)), Set.of(), Set.of(), Set.of(),
            Set.of(ChunkPos.pack((int) position.x >> 4, (int) position.z >> 4)));
    }

    private static Measurement measure(PagedNavigationFile artifact, Vec3 goal, Set<BlockPos> blocked, boolean forward)
            throws IOException {
        var region = region(goal);
        try (var graph = new Remote(artifact);
                var planner = forward ? new PagedNavigationPlanner(graph, region, START, false, SEED, null, blocked)
                    : new PagedNavigationPlanner(graph, region, START, false, SEED.obstacles(), null, blocked)) {
            return measure(graph, planner);
        }
    }

    private static Measurement measure(Remote graph, PagedNavigationPlanner planner) throws IOException {
        return measure(graph, planner, false);
    }

    private static Measurement measure(Remote graph, PagedNavigationPlanner planner, boolean prepareBetweenWindows) throws IOException {
        int startingRounds = graph.rounds;
        long startingLookups = graph.lookups;
        long started = System.nanoTime();
        RouteWindow previous = null;
        var points = new ArrayList<Vec3>();
        var types = new ArrayList<TraversalType>();
        int windows = 0;
        for (int slice = 0; slice < 20_000; slice++) {
            switch (planner.searchWindows(64, previous)) {
                case PagedRouteResult.Ready(var window) -> {
                    var route = window.route();
                    if (previous == null) points.add(route.waypoints().getFirst());
                    int from = Math.toIntExact(types.size() - window.startSegment());
                    points.addAll(route.waypoints().subList(from + 1, route.waypoints().size()));
                    types.addAll(route.segments().subList(from, route.segments().size()));
                    windows++;
                    if (window.last())
                        return new Measurement(new NavigationRoute(points, types), graph.rounds - startingRounds,
                            graph.incoming, graph.bytes, windows, graph.lookups - startingLookups, (System.nanoTime() - started) / 1e6);
                    if (prepareBetweenWindows) planner.prepareReverse(512);
                    previous = window;
                }
                case PagedRouteResult.Searching(var state) -> {
                    if (state instanceof NavigationSearchResult.AwaitingPages(var keys)) graph.load(keys);
                    else if (state instanceof NavigationSearchResult.Incomplete(var pages)) {
                        if (!pages.isEmpty()) graph.prefetch(pages);
                    } else throw new AssertionError(state);
                }
            }
        }
        throw new AssertionError("Physical planner exceeded the test's slice allowance");
    }

    private static PositionRegion region(Vec3 point) {
        return new PositionRegion(point.x, point.y, point.z, 0, 0, .25);
    }

    private record Measurement(NavigationRoute route, int rounds, int incoming, long bytes, int windows, long lookups,
            double milliseconds) {}

    private static final class Remote implements NavigationGraphAccess.Sharded, AutoCloseable {
        private final PagedNavigationFile file;
        private final boolean preloaded;
        private final NavigationPageCache cache = new NavigationPageCache(2048, 2_000_000);
        private final NavigationAccounting accounting = new NavigationAccounting();
        private int rounds, incoming;
        private long bytes, lookups;

        Remote(PagedNavigationFile file) { this(file, false); }
        Remote(PagedNavigationFile file, boolean preloaded) {
            this.file = file;
            this.preloaded = preloaded;
        }

        @Override public NavigationArtifactIdentity identity() { return file.identity(); }
        @Override public NavigationPageLookup acquire(Key key) {
            lookups++;
            if (preloaded && !cache.contains(key)) {
                try {
                    cache.put(key, file.sharded().lookup(key, CHECKPOINT).lookup(accounting));
                } catch (IOException failure) {
                    return new NavigationPageLookup.Failed(key.coordinate(), failure);
                }
            }
            return cache.acquire(key);
        }

        void load(Set<Key> keys) throws IOException {
            rounds++;
            prefetch(keys);
        }

        void prefetch(Set<Key> keys) throws IOException {
            var missing = keys.stream().filter(key -> !cache.contains(key)).toList();
            if (missing.size() >= 2 && missing.size() <= 8) {
                var batch = file.sharded().transferRequested(missing, 16_384, CHECKPOINT);
                bytes += batch.bytes().length;
                for (var received : PagedNavigationFile.receiveBatch(file.header(), missing, batch.bytes(), CHECKPOINT)) {
                    var key = received.page() == null ? missing.getFirst() : received.page().key();
                    if (key.kind() == ShardedNavigationPage.Kind.INCOMING) incoming++;
                    cache.put(key, received.lookup(accounting));
                }
                return;
            }
            for (var key : keys) {
                if (cache.contains(key)) continue;
                if (key.kind() == ShardedNavigationPage.Kind.INCOMING) incoming++;
                byte[] transfer = file.transferBatch(key, 16_384, CHECKPOINT);
                bytes += transfer.length;
                for (var received : PagedNavigationFile.receiveBatch(file.header(), key, transfer, CHECKPOINT))
                    cache.put(received.page() == null ? key : received.page().key(), received.lookup(accounting));
            }
        }

        @Override public void close() { cache.close(); }
    }

    private static final class Course {
        private final Map<NavigationNodeRef, NavigationNode> nodes = new HashMap<>();
        private final Map<NavigationNodeRef, List<NavigationPage.Arc>> outgoing = new HashMap<>();
        private final Map<NavigationNodeRef, List<NavigationNodeRef>> incoming = new HashMap<>();
        final Vec3 goal;

        Course(Vec3 goal) { this.goal = goal; }

        Course(int length) {
            var previous = node(START, NavigationNodeKind.GROUND);
            for (int step = 1; step <= length; step++) {
                var point = START.add(step * 4, step >= 5 && step < 11 ? 4 : 0, 0);
                var next = node(point, NavigationNodeKind.GROUND);
                if (step == 5) {
                    var low = node(point.add(0, -4, 0), NavigationNodeKind.LADDER);
                    var high = node(point.add(0, 0, 4), NavigationNodeKind.LADDER);
                    link(previous, low, TraversalType.CLIMB);
                    link(low, high, TraversalType.CLIMB);
                    link(high, next, TraversalType.CLIMB);
                } else if (step == 14) {
                    link(previous, next, TraversalType.WALK, List.of(DOOR));
                    var first = node(nodes.get(previous).position().add(0, 0, 8), NavigationNodeKind.GROUND);
                    var second = node(point.add(0, 0, 8), NavigationNodeKind.GROUND);
                    link(previous, first, TraversalType.WALK);
                    link(first, second, TraversalType.WALK);
                    link(second, next, TraversalType.WALK);
                } else {
                    link(previous, next, step == 11 ? TraversalType.JUMP : TraversalType.WALK);
                }
                if (step < 24 && step != 5 && step != 14) {
                    var deadEnd = node(point.add(0, 0, 4), NavigationNodeKind.GROUND);
                    link(next, deadEnd, TraversalType.WALK);
                }
                if (step < 24 && step != 13 && step != 14) {
                    var otherRoom = node(point.add(0, 0, 8), NavigationNodeKind.GROUND);
                    link(otherRoom, next, TraversalType.WALK);
                }
                previous = next;
            }
            goal = nodes.get(previous).position();
        }

        private NavigationNodeRef node(Vec3 point, NavigationNodeKind kind) {
            var ref = new NavigationNodeRef(NavigationPageId.containing(point), 0);
            if (nodes.putIfAbsent(ref, new NavigationNode(0, point, kind)) != null)
                throw new IllegalArgumentException("Repeated test node page " + ref);
            return ref;
        }

        private void link(NavigationNodeRef from, NavigationNodeRef to, TraversalType type) {
            link(from, to, type, List.of());
        }

        private void link(NavigationNodeRef from, NavigationNodeRef to, TraversalType type, List<BlockPos> portals) {
            var position = nodes.get(to).position();
            var passage = List.of(position);
            var arc = new NavigationPage.Arc(to, type, type.passageCost(nodes.get(from).position(), passage), passage, portals);
            outgoing.computeIfAbsent(from, ignored -> new ArrayList<>()).add(arc);
            incoming.computeIfAbsent(to, ignored -> new ArrayList<>()).add(from);
        }

        PagedNavigationFile open(Path scratch) throws IOException {
            var pages = new TreeMap<Key, ShardedNavigationPage>();
            nodes.forEach((ref, node) -> {
                var out = outgoing.getOrDefault(ref, List.of());
                var in = incoming.getOrDefault(ref, List.of());
                var key = Key.nodes(ref.page(), 0);
                pages.put(key, new ShardedNavigationPage.Nodes(key, List.of(new ShardedNavigationPage.Node(node, out.size(), in.size()))));
                if (!out.isEmpty()) {
                    var next = Key.adjacency(ref, ShardedNavigationPage.Kind.OUTGOING, 0);
                    pages.put(next, new ShardedNavigationPage.Outgoing(next, out));
                }
                if (!in.isEmpty()) {
                    var previous = Key.adjacency(ref, ShardedNavigationPage.Kind.INCOMING, 0);
                    pages.put(previous, new ShardedNavigationPage.Incoming(previous, in));
                }
            });
            var path = scratch.resolve("multi-floor-navigation.bin");
            var identity = ShardedNavigationFile.write(path, pages.values(), CHECKPOINT);
            var input = new NavigationValidationInput(List.of(region(START), region(goal)), PathNetworkDefinition.EMPTY);
            PagedNavigationFile.sealShardedPaths(path, identity, 1, input, ignored -> List.of(), CHECKPOINT);
            return PagedNavigationFile.open(path, CHECKPOINT);
        }
    }
}
