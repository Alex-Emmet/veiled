package net.methanium.veiled.infrastructure.navigation.page;

import net.methanium.veiled.spatial.navigation.format.NavigationArtifactHeader.Totals;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraphValidator;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchResult;
import net.methanium.veiled.infrastructure.navigation.search.PagedNavigationPlanner;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PagedNavigationFileTest {
    private static final Runnable CHECKPOINT = () -> {};
    private static final Vec3 START = new Vec3(1.75, 1, 2);
    private static final Vec3 DETOUR = new Vec3(1, 1, 3);
    private static final Vec3 GOAL = new Vec3(4.25, 1, 2);
    private static final BlockPos DOOR = new BlockPos(3, 1, 2);
    private static final NavigationPageId START_PAGE = NavigationPageId.containing(START);
    private static final NavigationPageId GOAL_PAGE = NavigationPageId.containing(GOAL);
    private static final NavigationNodeRef START_REF = new NavigationNodeRef(START_PAGE, 0);
    private static final NavigationNodeRef DETOUR_REF = new NavigationNodeRef(START_PAGE, 1);
    private static final NavigationNodeRef GOAL_REF = new NavigationNodeRef(GOAL_PAGE, 0);

    @Test void awaitsPagesAndRepairsAfterTheUnusedDoorOpens(@TempDir Path root) throws Exception {
        Path file = root.resolve("navigation.bin");
        PagedNavigationFile.write(file, 1, fixture(true), List.of(region(START), region(GOAL)), CHECKPOINT);
        var accounting = new NavigationAccounting();
        try (var artifact = PagedNavigationFile.open(file, CHECKPOINT); var view = new View(artifact, accounting);
             var planner = new PagedNavigationPlanner(view, region(GOAL), START, false,
                 NavigationObstacles.EMPTY, null, Set.of(DOOR))) {
            var beforeStart = assertInstanceOf(NavigationSearchResult.AwaitingPages.class, planner.search(128));
            assertEquals(Set.of(ShardedNavigationPage.Key.nodes(START_PAGE, 0)), beforeStart.pages());

            view.load(START_PAGE);
            var beforeGoal = assertInstanceOf(NavigationSearchResult.AwaitingPages.class, planner.search(128));
            assertEquals(Set.of(ShardedNavigationPage.Key.nodes(GOAL_PAGE, 0)), beforeGoal.pages());

            view.load(GOAL_PAGE);
            var detour = assertInstanceOf(NavigationSearchResult.Found.class, planner.search(128)).route();
            assertEquals(List.of(START, DETOUR, GOAL), detour.waypoints());

            long retained = planner.retainedUnits();
            view.evict(START_PAGE);
            planner.access(Set.of());
            var waiting = assertInstanceOf(NavigationSearchResult.AwaitingPages.class, planner.search(128));
            assertEquals(Set.of(ShardedNavigationPage.Key.nodes(START_PAGE, 0)), waiting.pages());
            assertTrue(planner.retainedUnits() >= retained);

            view.load(START_PAGE);
            var shortcut = assertInstanceOf(NavigationSearchResult.Found.class, planner.search(128)).route();
            assertEquals(List.of(START, GOAL), shortcut.waypoints());
            assertEquals(List.of(TraversalType.JUMP), shortcut.segments());
        }
        assertEquals(new NavigationAccounting.Usage(0, 0, 0), accounting.usage());
    }

    @Test void historicalRouteCanUseANodeBeyondTheShardedLocalLimit(@TempDir Path root) throws Exception {
        var start = new NavigationNodeRef(START_PAGE, ShardedNavigationPage.NODES_PER_SHARD);
        var nodes = new java.util.ArrayList<NavigationPage.Node>();
        for (int i = 0; i < start.localId(); i++) {
            nodes.add(new NavigationPage.Node(new NavigationNode(i, new Vec3(.25, 3.75, .25)), List.of(), List.of()));
        }
        var go = new NavigationPage.Arc(GOAL_REF, TraversalType.WALK, START.distanceTo(GOAL), List.of(GOAL), List.of());
        var back = new NavigationPage.Arc(start, TraversalType.WALK, GOAL.distanceTo(START), List.of(START), List.of());
        nodes.add(new NavigationPage.Node(new NavigationNode(start.localId(), START), List.of(go), List.of(GOAL_REF)));
        var target = new NavigationPage.Node(new NavigationNode(GOAL_REF.localId(), GOAL), List.of(back), List.of(start));
        var path = root.resolve("navigation.bin");
        PagedNavigationFile.write(path, 1, List.of(new NavigationPage(START_PAGE, nodes),
            new NavigationPage(GOAL_PAGE, List.of(target))), List.of(region(START), region(GOAL)), CHECKPOINT);

        try (var artifact = PagedNavigationFile.open(path, CHECKPOINT); var view = new View(artifact, new NavigationAccounting());
                var planner = new PagedNavigationPlanner(view, region(GOAL), START, false, NavigationObstacles.EMPTY, null, Set.of())) {
            view.load(START_PAGE);
            view.load(GOAL_PAGE);
            var route = assertInstanceOf(NavigationSearchResult.Found.class, planner.search(128)).route();
            assertEquals(List.of(START, GOAL), route.waypoints());
        }
    }

    @Test void rejectsCorruptPageBytesAndReferences(@TempDir Path root) throws Exception {
        Path file = root.resolve("navigation.bin");
        PagedNavigationFile.write(file, 1, fixture(true), List.of(), CHECKPOINT);
        try (var artifact = PagedNavigationFile.open(file, CHECKPOINT)) {
            byte[] transfer = artifact.transfer(START_PAGE, CHECKPOINT);
            transfer[transfer.length - 1] ^= 1;
            assertThrows(InvalidNavigationArtifactException.class,
                () -> PagedNavigationFile.receive(artifact.header(), START_PAGE, transfer, CHECKPOINT));

            var gap = new NavigationPageId(START_PAGE.value() + 1);
            var absent = PagedNavigationFile.receive(artifact.header(), gap, artifact.transfer(gap, CHECKPOINT), CHECKPOINT);
            assertNull(absent.page());
            assertEquals(GOAL_PAGE, absent.successor());
        }

        assertThrows(InvalidNavigationArtifactException.class, () ->
            PagedNavigationFile.write(file, 2, List.of(fixture(true).getFirst()), List.of(), CHECKPOINT));
        assertThrows(MapCompilationException.class, () ->
            PagedNavigationFile.write(file, 2, fixture(false), List.of(region(START), region(GOAL)), CHECKPOINT));

        try (var artifact = PagedNavigationFile.open(file, CHECKPOINT)) {
            assertEquals(1, artifact.revision());
            assertEquals(new Totals(2, 3, 4), artifact.totals());
        }
    }

    @Test void writesAndReadsBeyondLegacyTotalWithBoundedPages(@TempDir Path root) throws Exception {
        Path file = root.resolve("navigation.bin");
        int count = NavigationGraphValidator.MAX_NODES / NavigationPage.MAX_NODES + 1;
        Iterable<NavigationPage> pages = () -> IntStream.range(0, count).mapToObj(PagedNavigationFileTest::densePage).iterator();
        PagedNavigationFile.write(file, 5, pages, List.of(), CHECKPOINT);
        try (var artifact = PagedNavigationFile.open(file, CHECKPOINT)) {
            assertTrue(artifact.totals().nodes() > NavigationGraphValidator.MAX_NODES);
            assertEquals(count, artifact.totals().pages());
            assertEquals(NavigationPage.MAX_NODES, artifact.page(NavigationPageId.at(count - 1, 0, 0), CHECKPOINT).nodes().size());
        }
    }

    @Test void authenticatesPathCatalogueAndChunksAlongsidePhysicalPages(@TempDir Path root) throws Exception {
        Path file = root.resolve("navigation.bin");
        var target = region(GOAL);
        var destinations = List.of(region(START), target);
        PagedNavigationFile.write(file, 1, fixture(true), destinations, CHECKPOINT);

        var from = new UUID(0, 1);
        var to = new UUID(0, 2);
        var link = new PathLink(new UUID(0, 3), from, to, PathLink.Direction.FORWARD);
        var definition = new PathNetworkDefinition(List.of(new PathPoint(from, START.x, START.y, START.z),
            new PathPoint(to, GOAL.x, GOAL.y, GOAL.z)), List.of(link));
        var input = new NavigationValidationInput(destinations, definition);
        byte[] oldHeader;
        try (var artifact = PagedNavigationFile.open(file, CHECKPOINT)) {
            oldHeader = artifact.header();
            assertEquals(PagedNavigationFile.HISTORICAL_FORMAT, artifact.identity().formatVersion());
            assertThrows(InvalidNavigationArtifactException.class, () -> artifact.validatePaths(input, CHECKPOINT));
        }

        var piece = new CompiledPathPiece(START, TraversalType.WALK, START.distanceTo(GOAL), List.of(GOAL), List.of(DOOR));
        PagedNavigationFile.sealPaths(file, definition, writer -> {
            writer.points(List.of(new CompiledPathNetwork.Point(from, START, START_REF),
                new CompiledPathNetwork.Point(to, GOAL, GOAL_REF)));
            writer.connection(new CompiledPathNetwork.Connection(link.id(), from, to, List.of(piece)));
            writer.terminal(new CompiledPathNetwork.Terminal(to, DestinationKey.of(target), target, GOAL, List.of()));
            return List.of();
        }, CHECKPOINT);

        try (var artifact = PagedNavigationFile.open(file, CHECKPOINT)) {
            assertEquals(PagedNavigationFile.STRAIGHT_PATH_FORMAT, artifact.identity().formatVersion());
            artifact.validate(destinations, CHECKPOINT);
            artifact.validatePaths(input, CHECKPOINT);
            assertThrows(InvalidNavigationArtifactException.class, () ->
                artifact.validatePaths(new NavigationValidationInput(destinations, PathNetworkDefinition.EMPTY), CHECKPOINT));

            var catalogueKey = new PathAssetKey.Catalogue();
            var chunkKey = new PathAssetKey.ConnectionChunk(0, 0);
            byte[] header = artifact.header();
            byte[] catalogue = artifact.transferPath(catalogueKey, CHECKPOINT);
            byte[] chunk = artifact.transferPath(chunkKey, CHECKPOINT);
            assertEquals(List.of(from, to), PagedNavigationFile.receiveCatalogue(header, catalogue, CHECKPOINT)
                .points().stream().map(CompiledPathNetwork.Point::id).toList());
            assertEquals(List.of(piece), PagedNavigationFile.receiveChunk(header, chunkKey, chunk, CHECKPOINT));
            assertEquals(GOAL, PagedNavigationFile.receive(header, GOAL_PAGE, artifact.transfer(GOAL_PAGE, CHECKPOINT), CHECKPOINT)
                .page().nodes().getFirst().geometry().position());
            assertThrows(InvalidNavigationArtifactException.class, () ->
                PagedNavigationFile.receiveCatalogue(header, chunk, CHECKPOINT));
            assertThrows(InvalidNavigationArtifactException.class, () ->
                PagedNavigationFile.receiveChunk(oldHeader, chunkKey, chunk, CHECKPOINT));
            assertThrows(InvalidNavigationArtifactException.class, () ->
                PagedNavigationFile.receiveChunk(header, chunkKey, java.util.Arrays.copyOf(chunk, chunk.length - 1), CHECKPOINT));
            chunk[chunk.length - 1] ^= 1;
            assertThrows(InvalidNavigationArtifactException.class, () ->
                PagedNavigationFile.receiveChunk(header, chunkKey, chunk, CHECKPOINT));
            java.nio.ByteBuffer.wrap(header).putLong(PagedNavigationFile.HEADER_BYTES + Long.BYTES, Long.MAX_VALUE);
            assertThrows(InvalidNavigationArtifactException.class, () ->
                PagedNavigationFile.receiveCatalogue(header, catalogue, CHECKPOINT));
        }
    }

    @Test void routedValidationRejectsAValidPieceWithTheWrongPhysicalWitness(@TempDir Path root) throws Exception {
        Path file = root.resolve("routed.bin");
        PagedNavigationFile.write(file, 1, fixture(true), List.of(), CHECKPOINT);

        var from = new CompiledPathNetwork.Point(new UUID(0, 1), START, START_REF);
        var to = new CompiledPathNetwork.Point(new UUID(0, 2), DETOUR, DETOUR_REF);
        var link = new PathLink(new UUID(0, 3), from.id(), to.id(), PathLink.Direction.FORWARD);
        var definition = new PathNetworkDefinition(List.of(new PathPoint(from.id(), START.x, START.y, START.z),
            new PathPoint(to.id(), DETOUR.x, DETOUR.y, DETOUR.z)), List.of(link));
        var piece = new CompiledPathPiece(START, TraversalType.WALK, START.distanceTo(DETOUR), List.of(DETOUR), List.of());
        PagedNavigationFile.sealRoutedPaths(file, definition, writer -> {
            writer.points(List.of(from, to));
            writer.routedConnection(link.id(), from, to, sink -> sink.accept(new PhysicalArcRef(START_REF, 0), piece));
            return List.of();
        }, CHECKPOINT);

        try (var artifact = PagedNavigationFile.open(file, CHECKPOINT)) {
            var failure = assertThrows(InvalidNavigationArtifactException.class,
                () -> artifact.validatePaths(new NavigationValidationInput(List.of(), definition), CHECKPOINT));
            assertEquals("Authored passage differs from its witnessed physical arc", failure.getMessage());
        }
    }

    private static NavigationPage densePage(int page) {
        var id = NavigationPageId.at(page, 0, 0);
        int x = id.x() * NavigationPageId.BLOCKS_PER_SIDE;
        var nodes = IntStream.range(0, NavigationPage.MAX_NODES).mapToObj(i ->
            new NavigationPage.Node(new NavigationNode(i, new Vec3(x + i / 2048.0, 1, 1)), List.of(), List.of())).toList();
        return new NavigationPage(id, nodes);
    }

    private static PositionRegion region(Vec3 point) {
        return new PositionRegion(new PositionTarget(new PositionAnchor(point.x, point.y, point.z, 0, 0), .2, .2));
    }

    private static List<NavigationPage> fixture(boolean returnFromGoal) {
        var direct = new NavigationPage.Arc(GOAL_REF, TraversalType.JUMP, 2.5, List.of(GOAL), List.of(DOOR));
        var around = new NavigationPage.Arc(DETOUR_REF, TraversalType.WALK, START.distanceTo(DETOUR), List.of(DETOUR), List.of());
        var onward = new NavigationPage.Arc(GOAL_REF, TraversalType.WALK, 5, List.of(GOAL), List.of());
        var back = new NavigationPage.Arc(START_REF, TraversalType.WALK, 3, List.of(START), List.of());
        var start = new NavigationPage.Node(new NavigationNode(0, START), List.of(direct, around),
            returnFromGoal ? List.of(GOAL_REF) : List.of());
        var detour = new NavigationPage.Node(new NavigationNode(1, DETOUR), List.of(onward), List.of(START_REF));
        var goal = new NavigationPage.Node(new NavigationNode(0, GOAL), returnFromGoal ? List.of(back) : List.of(),
            List.of(START_REF, DETOUR_REF));
        return List.of(new NavigationPage(START_PAGE, List.of(start, detour)), new NavigationPage(GOAL_PAGE, List.of(goal)));
    }

    private static final class View implements NavigationGraphAccess, AutoCloseable {
        private final PagedNavigationFile file;
        private final NavigationAccounting accounting;
        private final HashMap<NavigationPageId, NavigationPageLookup> pages = new HashMap<>();

        View(PagedNavigationFile file, NavigationAccounting accounting) { this.file = file; this.accounting = accounting; }

        void load(NavigationPageId id) throws IOException {
            var verified = PagedNavigationFile.receive(file.header(), id, file.transfer(id, CHECKPOINT), CHECKPOINT);
            pages.put(id, verified.page() == null ? new NavigationPageLookup.Absent(verified.successor())
                : new NavigationPageLookup.Available(new NavigationPageLease(verified.page(), accounting)));
        }

        void evict(NavigationPageId id) {
            if (pages.remove(id) instanceof NavigationPageLookup.Available available) available.lease().close();
        }

        @Override public NavigationArtifactIdentity identity() { return file.identity(); }

        @Override public NavigationPageLookup acquire(NavigationPageId id) {
            var entry = pages.get(id);
            if (entry instanceof NavigationPageLookup.Available available) return new NavigationPageLookup.Available(available.lease().retain());
            return entry == null ? new NavigationPageLookup.Missing(id) : entry;
        }

        @Override public void close() {
            for (var entry : pages.values()) {
                if (entry instanceof NavigationPageLookup.Available available) available.lease().close();
            }
        }
    }
}
