package net.methanium.veiled.infrastructure.navigation.search;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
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

    @Test void repairsWithOneResidentCostPageAndCleansUpAfterTheActiveSlice(@TempDir Path scratch) throws Exception {
        var graph = new FourPages();
        var target = new PositionRegion(new PositionTarget(new PositionAnchor(point(3).x, 1, 2, 0, 0), .2, .2));
        try (var planner = new PagedNavigationPlanner(graph, target, point(0), false,
                NavigationObstacles.EMPTY, null, Set.of(DOOR), 1, scratch)) {
            assertTrue(spillFiles(scratch).isEmpty());
            assertEquals(List.of(point(0), point(2), point(3)), route(planner).waypoints());
            var tracked = spillFiles(scratch);
            assertEquals(1, tracked.size());
            assertTrue(Files.size(tracked.getFirst()) > 0);

            planner.access(Set.of());
            assertEquals(List.of(point(0), point(1), point(2), point(3)), route(planner).waypoints());
            assertEquals(0, graph.accounting.usage().graphUnits());

            verifyRetirement(planner, tracked.getFirst());
            assertTrue(spillFiles(scratch).isEmpty());
        }
    }

    private static void verifyRetirement(PagedNavigationPlanner planner, Path spill) throws Exception {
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
                assertTrue(Files.isRegularFile(spill));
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
            return new NavigationArtifactIdentity("1".repeat(64), PagedNavigationFile.FORMAT_VERSION, NavigationGraph.STANDARD_PLAYER);
        }

        @Override public NavigationPageLookup acquire(NavigationPageId id) {
            for (var page : pages) {
                if (page.id().equals(id)) return new NavigationPageLookup.Available(new NavigationPageLease(page, accounting));
            }
            return new NavigationPageLookup.Absent(null);
        }
    }
}
