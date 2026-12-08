package net.methanium.veiled.infrastructure.navigation.search;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PagedNavigationSpillTest {
    private static final BlockPos DOOR = new BlockPos(3, 1, 2);

    @Test void diskFrontierPreservesEqualPriorityHeapOrder(@TempDir Path scratch) throws Exception {
        var order = java.util.Comparator.comparing(PagedNavigationFrontier.Entry::key);
        var memory = new java.util.PriorityQueue<>(order);
        try (var disk = new PagedNavigationFrontier(scratch, 1)) {
            for (int i = 0; i < 100; i++) {
                var entry = new PagedNavigationFrontier.Entry(new NavigationNodeRef(NavigationPageId.at(0, 0, 0), i, 0),
                    new NavigationPriority(i % 7, i % 3), i + 1);
                memory.add(entry);
                disk.push(entry);
                if (i % 2 == 0) {
                    assertEquals(memory.remove(), disk.peek());
                    disk.removeHead();
                }
            }
            while (!memory.isEmpty()) {
                assertEquals(memory.remove(), disk.peek());
                disk.removeHead();
            }
            assertNull(disk.peek());
        }
        assertTrue(spillFiles(scratch).isEmpty());
    }

    @Test void repairsWithOneResidentCostPageAndCleansUpAfterTheActiveSlice(@TempDir Path scratch) throws Exception {
        var graph = new FourPages();
        var target = new PositionRegion(new PositionTarget(new PositionAnchor(point(3).x, 1, 2, 0, 0), .2, .2));
        try (var planner = new PagedNavigationPlanner(graph, target, point(0), false,
                NavigationObstacles.EMPTY, null, Set.of(DOOR), 1, scratch)) {
            assertTrue(spillFiles(scratch).isEmpty());
            assertEquals(List.of(point(0), point(2), point(3)), route(planner).waypoints());
            var tracked = spillFiles(scratch);
            assertEquals(2, tracked.size());
            for (var path : tracked) assertTrue(Files.size(path) > 0);

            planner.access(Set.of());
            assertEquals(List.of(point(0), point(1), point(2), point(3)), route(planner).waypoints());
            assertEquals(0, graph.accounting.usage().graphUnits());

            verifyRetirement(planner, tracked);
            assertTrue(spillFiles(scratch).isEmpty());
        }
    }

    @Test void pagedWindowsUseTheSameValidatedRouteWithSmallAndLargeCaches(@TempDir Path scratch) throws Exception {
        var target = new PositionRegion(new PositionTarget(new PositionAnchor(point(3).x, 1, 2, 0, 0), .2, .2));
        for (int allowance : List.of(1, 32)) {
            try (var planner = new PagedNavigationPlanner(new FourPages(), target, point(0), false,
                    NavigationObstacles.EMPTY, null, Set.of(), allowance, scratch)) {
                var window = window(planner, null);
                assertTrue(window.last());
                assertEquals(List.of(point(0), point(1), point(2), point(3)), window.route().waypoints());
            }
            assertTrue(spillFiles(scratch).isEmpty());
        }
    }

    @Test void coldBranchingRouteLoadsPredecessorsInFewerRounds(@TempDir Path scratch) throws Exception {
        int serialRounds = coldBranchingRoute(scratch, false);
        int batchedRounds = coldBranchingRoute(scratch, true);
        assertEquals(8, serialRounds);
        assertEquals(2, batchedRounds);
    }

    @Test void coldGoalLookaheadKeepsTheRequiredPageFirst(@TempDir Path scratch) throws Exception {
        var existing = new FourPages();
        var graph = new NavigationGraphAccess() {
            @Override public NavigationArtifactIdentity identity() { return existing.identity(); }
            @Override public NavigationPageLookup acquire(NavigationPageId id) {
                return id.x() < 10 ? existing.acquire(id) : new NavigationPageLookup.Missing(id);
            }
        };
        var target = new PositionRegion(new PositionTarget(new PositionAnchor(point(12).x, 1, 2, 0, 0), 8, .2));
        try (var planner = new PagedNavigationPlanner(graph, target, point(0), false,
                NavigationObstacles.EMPTY, null, Set.of(), 1, scratch)) {
            var waiting = assertInstanceOf(NavigationSearchResult.AwaitingPages.class, planner.search(1024));
            assertEquals(4, waiting.pages().size());
            assertEquals(Key.nodes(NavigationPageId.at(10, 0, -2), 0), waiting.pages().iterator().next());
        }
    }

    private static int coldBranchingRoute(Path scratch, boolean batch) throws IOException {
        int goal = 9;
        var pages = new HashMap<NavigationPageId, NavigationPage>();
        pages.put(ref(0).page(), page(0, List.of(arc(1, 4, List.of())), List.of()));
        for (int i = 1; i < goal; i++)
            pages.put(ref(i).page(), page(i, List.of(arc(goal, (goal - i) * 4, List.of())),
                i == 1 ? List.of(ref(0)) : List.of()));
        var incoming = java.util.stream.IntStream.range(1, goal).mapToObj(PagedNavigationSpillTest::ref).toList();
        pages.put(ref(goal).page(), page(goal, List.of(), incoming));
        var loaded = new HashSet<>(Set.of(ref(0).page(), ref(goal).page()));
        var accounting = new NavigationAccounting();
        var identity = new FourPages().identity();
        var graph = new NavigationGraphAccess() {
            @Override public NavigationArtifactIdentity identity() { return identity; }
            @Override public NavigationPageLookup acquire(NavigationPageId id) {
                var page = pages.get(id);
                if (page == null) return new NavigationPageLookup.Absent(null);
                if (!loaded.contains(id)) return new NavigationPageLookup.Missing(id);
                return new NavigationPageLookup.Available(new NavigationPageLease(page, accounting));
            }
        };
        var target = new PositionRegion(new PositionTarget(new PositionAnchor(point(goal).x, 1, 2, 0, 0), .2, .2));
        try (var planner = new PagedNavigationPlanner(graph, target, point(0), false,
                NavigationObstacles.EMPTY, null, Set.of(), 1, scratch)) {
            for (int rounds = 0; rounds <= goal; rounds++) {
                var result = planner.search(1024);
                if (result instanceof NavigationSearchResult.Found found) {
                    assertEquals(List.of(point(0), point(1), point(goal)), found.route().waypoints());
                    assertEquals(0, accounting.usage().graphUnits());
                    return rounds;
                }
                var waiting = assertInstanceOf(NavigationSearchResult.AwaitingPages.class, result);
                assertTrue(waiting.pages().size() <= 4);
                for (var key : waiting.pages()) {
                    assertTrue(loaded.add(key.coordinate()));
                    if (!batch) break;
                }
            }
        }
        return fail("Cold route did not settle");
    }

    @Test void aSealedWitnessPreservesEveryPointBeyondTheDisplayContainerLimit(@TempDir Path scratch) throws Exception {
        int segments = NavigationRoute.MAX_WAYPOINTS;
        try (var witness = new PhysicalRouteWitness(scratch, point(0))) {
            for (int first = 0; first < segments; first += 3) {
                int end = Math.min(segments, first + 3);
                var points = java.util.stream.IntStream.rangeClosed(first + 1, end)
                    .mapToObj(PagedNavigationSpillTest::point).toList();
                witness.append(ref(first), ref(end), TraversalType.WALK, points, List.of(), NavigationDeadline.countOnly().checkpoint());
            }
            assertThrows(IllegalStateException.class, () -> witness.advance(null, 10, NavigationDeadline.countOnly()));
            witness.seal();
            var collected = new java.util.ArrayList<Vec3>();
            RouteWindow previous = null;
            long expectedSegment = 0;
            do {
                RouteWindow next = null;
                while (next == null) next = witness.advance(previous, 1, NavigationDeadline.countOnly());
                assertEquals(expectedSegment, next.startSegment());
                int overlap = previous == null ? 0 : 4;
                collected.addAll(next.route().waypoints().subList(previous == null ? 0 : overlap + 1,
                    next.route().waypoints().size()));
                assertTrue(next.route().waypoints().size() <= 257);
                assertEquals(next.startSegment() * 4.0, next.startDistance());
                expectedSegment += next.route().segments().size() - 4;
                previous = next;
            } while (!previous.last());
            assertEquals(java.util.stream.IntStream.rangeClosed(0, segments)
                .mapToObj(PagedNavigationSpillTest::point).toList(), collected);
        }
        assertTrue(spillFiles(scratch).isEmpty());
    }

    @Test void ordinaryPlannerSealsALongWitnessBeforeDeliveringItsFirstWindow(@TempDir Path scratch) throws Exception {
        int end = NavigationRoute.MAX_WAYPOINTS;
        var target = new PositionRegion(new PositionTarget(new PositionAnchor(point(end).x, 1, 2, 0, 0), .2, .2));
        var graph = new NavigationGraphAccess() {
            private final NavigationAccounting accounting = new NavigationAccounting();
            @Override public NavigationArtifactIdentity identity() { return new FourPages().identity(); }
            @Override public NavigationPageLookup acquire(NavigationPageId id) {
                int index = id.x();
                if (index < 0 || index > end || index % 3 != 0 && index != end || !id.equals(ref(index).page()))
                    return new NavigationPageLookup.Absent(null);
                int next = Math.min(end, index + 3);
                var arcs = index == end ? List.<NavigationPage.Arc>of() : List.of(new NavigationPage.Arc(ref(next),
                    TraversalType.WALK, (next - index) * 4.0,
                    java.util.stream.IntStream.rangeClosed(index + 1, next).mapToObj(PagedNavigationSpillTest::point).toList(), List.of()));
                var incoming = index == 0 ? List.<NavigationNodeRef>of() : List.of(ref(index == end ? end - end % 3 : index - 3));
                return new NavigationPageLookup.Available(new NavigationPageLease(page(index, arcs, incoming), accounting));
            }
        };
        try (var planner = new PagedNavigationPlanner(graph, target, point(0), false,
                NavigationObstacles.EMPTY, null, Set.of(), 1, scratch)) {
            RouteWindow previous = null;
            var collected = new java.util.ArrayList<Vec3>();
            do {
                RouteWindow next = null;
                for (int slice = 0; next == null && slice < 20_000; slice++) {
                    var result = planner.searchWindows(64, previous);
                    if (result instanceof PagedRouteResult.Ready ready) next = ready.window();
                    else assertInstanceOf(NavigationSearchResult.Incomplete.class, ((PagedRouteResult.Searching) result).state());
                }
                assertNotNull(next);
                collected.addAll(next.route().waypoints().subList(previous == null ? 0 : 5, next.route().waypoints().size()));
                previous = next;
            } while (!previous.last());
            assertEquals(java.util.stream.IntStream.rangeClosed(0, end).mapToObj(PagedNavigationSpillTest::point).toList(), collected);
        }
        assertTrue(spillFiles(scratch).isEmpty());
    }

    @Test void spillDirectoryHasAFixedResidentIndex(@TempDir Path scratch) throws Exception {
        try (var costs = new PagedNavigationCosts(1, scratch)) {
            for (int index = 0; index < 1100; index++)
                costs.put(ref(index), new PagedNavigationCosts.State(index, index + 1, false, true, index, index + 2));
            assertTrue(costs.retainedUnits() <= 1030);
            for (int index = 1099; index >= 0; index--)
                assertEquals(new PagedNavigationCosts.State(index, index + 1, false, true, index, index + 2), costs.get(ref(index)));
            assertTrue(costs.retainedUnits() <= 1030);
        }
        assertTrue(spillFiles(scratch).isEmpty());
    }

    private static RouteWindow window(PagedNavigationPlanner planner, RouteWindow previous) throws IOException {
        for (int slice = 0; slice < 512; slice++) {
            var result = planner.searchWindows(1, previous);
            if (result instanceof PagedRouteResult.Ready ready) return ready.window();
            assertInstanceOf(NavigationSearchResult.Incomplete.class, ((PagedRouteResult.Searching) result).state());
        }
        return fail("Paged route window did not settle");
    }

    private static void verifyRetirement(PagedNavigationPlanner planner, List<Path> spills) throws Exception {
        try (var worker = Executors.newSingleThreadExecutor()) {
            var controller = new NavigationSearchController(worker, Runnable::run);
            var started = new CompletableFuture<Void>();
            var resume = new CompletableFuture<Void>();
            controller.request(() -> {
                started.complete(null);
                resume.join();
                return planner.search(1);
            }, ignored -> fail("Retired search was installed"), error -> fail(error), planner.retainWork());
            try {
                started.get(5, TimeUnit.SECONDS);
                controller.cancel();
                var retired = planner.retire();
                assertFalse(retired.isDone());
                for (var spill : spills) assertTrue(Files.isRegularFile(spill));
                resume.complete(null);
                retired.get(5, TimeUnit.SECONDS);
            } finally {
                resume.complete(null);
            }
        }
    }

    private static List<Path> spillFiles(Path scratch) throws IOException {
        try (var files = Files.list(scratch)) {
            return files.toList();
        }
    }

    private static NavigationRoute route(PagedNavigationPlanner planner) throws IOException {
        for (int slice = 0; slice < 128; slice++) {
            var result = planner.search(1);
            if (result instanceof NavigationSearchResult.Found found) return found.route();
            assertInstanceOf(NavigationSearchResult.Incomplete.class, result);
        }
        return fail("Navigation did not settle");
    }

    private static Vec3 point(int index) { return new Vec3(1.75 + index * 4, 1, 2); }

    private static NavigationNodeRef ref(int index) {
        return new NavigationNodeRef(NavigationPageId.containing(point(index)), 0);
    }

    private static NavigationPage.Arc arc(int target, double cost, List<BlockPos> portals) {
        return new NavigationPage.Arc(ref(target), TraversalType.WALK, cost, List.of(point(target)), portals);
    }

    private static NavigationPage page(int index, List<NavigationPage.Arc> arcs, List<NavigationNodeRef> incoming) {
        return new NavigationPage(ref(index).page(), List.of(new NavigationPage.Node(new NavigationNode(0, point(index)), arcs, incoming)));
    }

    private static final class FourPages implements NavigationGraphAccess {
        private final NavigationAccounting accounting = new NavigationAccounting();
        private final List<NavigationPage> pages = List.of(
            page(0, List.of(arc(1, 4, List.of(DOOR)), arc(2, 9, List.of())), List.of()),
            page(1, List.of(arc(2, 4, List.of())), List.of(ref(0))),
            page(2, List.of(arc(3, 4, List.of())), List.of(ref(0), ref(1))),
            page(3, List.of(), List.of(ref(2))));

        @Override public NavigationArtifactIdentity identity() {
            return new NavigationArtifactIdentity("1".repeat(64), PagedNavigationFile.FORMAT_VERSION,
                PagedNavigationFile.movement(PagedNavigationFile.FORMAT_VERSION).id());
        }

        @Override public NavigationPageLookup acquire(NavigationPageId id) {
            for (var page : pages) {
                if (page.id().equals(id)) return new NavigationPageLookup.Available(new NavigationPageLease(page, accounting));
            }
            return new NavigationPageLookup.Absent(null);
        }
    }
}
