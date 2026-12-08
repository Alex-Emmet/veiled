package net.methanium.veiled.infrastructure.navigation.compilation;

import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;


import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.Vec3;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NavigationGraphTest {
    @org.junit.jupiter.api.BeforeAll static void bootstrap() {
        net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest.loadActualClassificationTags();
    }
    private static NavigationGraph simple() {
        var a = new NavigationNode(0, new Vec3(0, 1, 0));
        var b = new NavigationNode(1, new Vec3(1, 1, 0));
        var c = new NavigationNode(2, new Vec3(1, 5, 0));
        return new NavigationGraph(7, NavigationGraph.STANDARD_PLAYER, List.of(a, b, c),
            List.of(List.of(new NavigationEdge(0, 1, 1, List.of(b.position()), List.of(0))), List.of(), List.of()), List.of(BlockPos.ZERO));
    }
    @Test void directedAccessAndMultipleFloorsRemainDistinct() {
        var graph = simple(); var finder = new NavigationGraphPathfinder();
        var target = new PositionRegion(1, 1, 0, 0, 0, .1);
        var allowed = new NavigationAccessSnapshot(1, true, Set.of());
        assertFalse(finder.find(graph, allowed, new Vec3(0, 1, 0), target).waypoints().isEmpty());
        assertTrue(finder.find(graph, new NavigationAccessSnapshot(2, true, Set.of(0)), new Vec3(0, 1, 0), target).waypoints().isEmpty());
        assertTrue(finder.find(graph, allowed, new Vec3(1, 1, 0), new PositionRegion(0, 1, 0, 0, 0, .1)).waypoints().isEmpty());
        assertTrue(finder.find(graph, allowed, new Vec3(0, 1, 0), new PositionRegion(1, 5, 0, 0, 0, .1)).waypoints().isEmpty());
        assertThrows(net.methanium.veiled.map.validation.MapCompilationException.class, () -> NavigationGraphValidator.validateDestinations(graph,
            List.of(new PositionRegion(0, 1, 0, 0, 0, .1), target)));
    }
    @Test void dStarLitePlansAndRepairsDirectedAccessChanges() {
        var graph = simple();
        var prepared = PreparedNavigationGraph.build(graph);
        var target = new PositionRegion(1, 1, 0, 0, 0, .1);
        var planner = new DStarLitePlanner(prepared, target, 0, new NavigationAccessSnapshot(1, true, Set.of()));
        var initial = planner.repairAndExtract(100);
        assertInstanceOf(NavigationSearchResult.Found.class, initial);
        assertEquals(1, prepared.reverseIndex().predecessors().length);
        var edge = graph.adjacency().get(0).getFirst();
        planner.access(new NavigationAccessSnapshot(2, true, Set.of(0)), List.of(edge));
        assertInstanceOf(NavigationSearchResult.Unreachable.class, planner.repairAndExtract(100));
        planner.access(new NavigationAccessSnapshot(3, true, Set.of()), List.of(edge));
        assertInstanceOf(NavigationSearchResult.Found.class, planner.repairAndExtract(100));
    }
    @Test void dStarLiteBoundaryOverlayRejectsAnEdgeAcrossAConcaveNotch() {
        var left = new NavigationNode(0, new Vec3(1, 0, 3));
        var right = new NavigationNode(1, new Vec3(4, 0, 3));
        var edge = new NavigationEdge(0, 1, 3, List.of(right.position()), List.of());
        var graph = new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER, List.of(left, right),
            List.of(List.of(edge), List.of()), List.of());
        var points = new ArrayList<net.methanium.veiled.map.cartography.model.MapPoint>();
        for (int[] point : new int[][] {{0, 0}, {5, 0}, {5, 5}, {3, 5}, {3, 2}, {2, 2}, {2, 5}, {0, 5}})
            points.add(new net.methanium.veiled.map.cartography.model.MapPoint(point[0], point[1]));
        var boundary = NavigationBoundaryClearance.compile(new net.methanium.veiled.map.model.geometry.PolygonArea(points));
        assertTrue(boundary.contains(NavigationBoundaryClearance.body(1, 3)));
        assertTrue(boundary.contains(NavigationBoundaryClearance.body(4, 3)));
        var planner = new DStarLitePlanner(PreparedNavigationGraph.build(graph), new PositionRegion(4, 0, 3, 0, 0, .1),
            0, new NavigationAccessSnapshot(1, true, Set.of()), boundary);
        assertInstanceOf(NavigationSearchResult.Unreachable.class, planner.repairAndExtract(100));
    }

    @Test void dStarLiteBudgetPreservesWorkAndRouteProgressMovesForward() {
        var graph = simple();
        var planner = new DStarLitePlanner(PreparedNavigationGraph.build(graph),
            new PositionRegion(1, 1, 0, 0, 0, .1), 0, new NavigationAccessSnapshot(1, true, Set.of()));
        assertInstanceOf(NavigationSearchResult.Incomplete.class, planner.repairAndExtract(1));
        assertInstanceOf(NavigationSearchResult.Found.class, planner.repairAndExtract(100));

        var progress = new NavigationRouteProgress();
        var route = new NavigationRoute(List.of(Vec3.ZERO, new Vec3(2, 0, 0), new Vec3(4, 0, 0)));
        progress.update(route, new Vec3(1.9, 0, 0));
        int cursor = progress.segmentIndex();
        progress.update(route, new Vec3(3.9, 0, 0));
        assertTrue(progress.segmentIndex() >= cursor);
        assertEquals(1, progress.segmentIndex());
    }
    @Test void routeSmootherUsesOnlyValidatedShortcuts() {
        var route = new NavigationRoute(List.of(Vec3.ZERO, new Vec3(1, 0, 0), new Vec3(2, 0, 0), new Vec3(3, 0, 0)));
        var smoother = new NavigationRouteSmoother();
        assertEquals(List.of(Vec3.ZERO, new Vec3(3, 0, 0)),
            smoother.smooth(route, (from, to) -> true).waypoints());
        assertEquals(route, smoother.smooth(route, (from, to) -> false));
    }
    @Test void navigationPolicyKeepsCarpetsFlatAndDecorationsNonblocking() {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        palette.set(5, 4, 5, Blocks.STONE.defaultBlockState());
        var carpetState = net.minecraft.core.registries.BuiltInRegistries.BLOCK
            .get(net.minecraft.resources.Identifier.fromNamespaceAndPath("minecraft", "white_carpet"))
            .orElseThrow().value().defaultBlockState();
        palette.set(5, 5, 5, carpetState);
        palette.set(6, 5, 5, Blocks.OAK_SIGN.defaultBlockState());
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "policy", "Policy", "policy", new CircularPlayArea(8, 8, 8),
            new VerticalPlayBounds(0, 12), null, List.of(), List.of(), net.methanium.veiled.config.model.GameConfigs.standard(), 1, null);
        var geometry = new CapturedMapGeometry(map, Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(palette)));
        var carpet = new BlockPos(5, 5, 5);
        var sign = new BlockPos(6, 5, 5);
        var collision = new NavigationCollisionSnapshot(geometry);
        assertEquals(NavigationBlockPolicy.Kind.CARPET,
            NavigationBlockPolicy.classify(geometry, carpet, geometry.getBlockState(carpet)));
        assertTrue(collision.supportShapes(carpet).isEmpty());
        assertFalse(collision.supportShapes(carpet.below()).isEmpty());
        assertEquals(NavigationBlockPolicy.Kind.AIR,
            NavigationBlockPolicy.classify(geometry, sign, geometry.getBlockState(sign)));
        assertTrue(geometry.getBlockState(sign).hasBlockEntity());
    }
    @Test void artifactRoundTripChecksumAndBounds() throws Exception {
        var graph = simple();
        byte[] bytes = NavigationArtifactCodec.encode(graph);
        try (var decoded = NavigationArtifactCodec.decode(bytes)) {
            assertEquals(graph, decoded.graph());
        }
        bytes[bytes.length / 2] ^= 1;
        assertThrows(java.io.IOException.class, () -> NavigationArtifactCodec.decode(bytes));
        assertThrows(java.io.IOException.class, () -> NavigationArtifactCodec.decode(new byte[4]));
        assertThrows(IllegalArgumentException.class, () -> new NavigationGraph(1, "unknown-profile", List.of(), List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER,
            List.of(new NavigationNode(0, Vec3.ZERO)), List.of(List.of(new NavigationEdge(0, 99, 1, List.of(Vec3.ZERO), List.of()))), List.of()));
    }
    @Test void preflightCountsVariableEdgeDataAndRejectsBeforeGraphAdmission() throws Exception {
        var small = simple();
        var last = small.nodes().get(1).position();
        var larger = new NavigationGraph(small.revision(), small.movementProfile(), small.nodes(),
            List.of(List.of(new NavigationEdge(0, 1, 1, List.of(Vec3.ZERO, last), List.of(0, 0))), List.of(), List.of()),
            small.portals());
        var admission = new NavigationAccounting();
        try (var encoded = NavigationBytes.copyOf(NavigationArtifactCodec.encode(larger), admission)) {
            var expected = NavigationShape.of(larger);
            var smaller = NavigationShape.of(small);
            assertEquals(smaller.nodes(), expected.nodes());
            assertEquals(smaller.edges(), expected.edges());
            assertTrue(expected.estimatedGraphBytes() > smaller.estimatedGraphBytes());
            assertEquals(2, expected.passagePoints());
            assertEquals(2, expected.portalReferences());

            var defaults = NavigationArtifactCodec.DEFAULT_POLICY;
            var preflight = NavigationArtifactCodec.preflight(encoded, defaults);
            assertEquals(expected.passagePoints(), preflight.passagePoints());
            assertEquals(expected.portalReferences(), preflight.portalReferences());
            var limited = new NavigationArtifactCodec.DecodePolicy(3, 1, 1, 2, 12, preflight.inflatedBytes());
            assertThrows(InvalidNavigationArtifactException.class, () ->
                NavigationArtifactCodec.decode(encoded, true, admission, limited));
            assertEquals(new NavigationAccounting.Usage(encoded.length(), 0, 0), admission.usage());

            var boundary = new NavigationArtifactCodec.DecodePolicy(3, 1, 2, 2, 12, preflight.inflatedBytes());
            try (var decoded = NavigationArtifactCodec.decode(encoded, true, admission, boundary)) {
                assertEquals(preflight, decoded.shape());
                assertEquals(larger, decoded.graph());
                var indexes = decoded.prepared().indexShape();
                assertEquals(2, indexes.portalEdgeReferences());
                assertEquals(1, indexes.allEdgeReferences());
                assertEquals(1, indexes.spatialBuckets());
                assertEquals(8 * Integer.BYTES, indexes.primitivePayloadBytes());
                assertEquals(0, admission.usage().temporaryUnits());
            }
        }
        assertEquals(new NavigationAccounting.Usage(0, 0, 0), admission.usage());
    }

    @Test void malformedGzipAndInterruptedPreflightDiscardOnlyTheirReservations() throws Exception {
        var admission = new NavigationAccounting();
        var intact = NavigationArtifactCodec.encode(simple());
        for (var bad : List.of(new byte[] {1, 2, 3}, Arrays.copyOf(intact, intact.length - 34))) {
            var output = new java.io.ByteArrayOutputStream();
            output.write(bad);
            output.write(java.util.HexFormat.of().parseHex(NavigationArtifactCodec.hash(bad)));
            try (var encoded = NavigationBytes.copyOf(output.toByteArray(), admission)) {
                assertThrows(InvalidNavigationArtifactException.class, () ->
                    NavigationArtifactCodec.decode(encoded, false, admission, NavigationArtifactCodec.DEFAULT_POLICY));
                assertEquals(new NavigationAccounting.Usage(encoded.length(), 0, 0), admission.usage());
            }
        }

        try (var encoded = NavigationBytes.copyOf(intact, admission)) {
            Thread.currentThread().interrupt();
            try {
                assertThrows(java.io.InterruptedIOException.class, () ->
                    NavigationArtifactCodec.decode(encoded, false, admission, NavigationArtifactCodec.DEFAULT_POLICY));
                assertEquals(new NavigationAccounting.Usage(encoded.length(), 0, 0), admission.usage());
            } finally {
                Thread.interrupted();
            }
        }
        assertEquals(new NavigationAccounting.Usage(0, 0, 0), admission.usage());
    }

    @Test void separateNavigationOwnersCanExceedFormerAggregateCapacity() {
        var accounting = new NavigationAccounting();
        var lobby = accounting.retain(NavigationAccounting.Kind.GRAPH_UNITS, 9_000_000);
        try (var match = accounting.retain(NavigationAccounting.Kind.GRAPH_UNITS, 8_000_000)) {
            assertEquals(17_000_000, accounting.usage().graphUnits());
            lobby.reduceTo(7_000_000);
            assertEquals(15_000_000, accounting.usage().graphUnits());
            lobby.close();
            lobby.close();
            assertEquals(8_000_000, accounting.usage().graphUnits());
        } finally {
            lobby.close();
        }
        assertEquals(new NavigationAccounting.Usage(0, 0, 0), accounting.usage());
    }

    @Test void fragmentOffsetsSupportLongTotalsAndExactMultiples() {
        int size = NavigationTransferData.FRAGMENT_BYTES;
        long count = NavigationFragmentLayout.count(Long.MAX_VALUE, size);
        assertEquals(Long.MAX_VALUE - (size - 1L), NavigationFragmentLayout.offset(Long.MAX_VALUE, size, count - 1));
        assertEquals(size - 1, NavigationFragmentLayout.length(Long.MAX_VALUE, size, count - 1));
        assertEquals(size, NavigationFragmentLayout.length(2L * size, size, 1));
        assertThrows(IllegalArgumentException.class, () -> NavigationFragmentLayout.offset(Long.MAX_VALUE, size, count));
    }

    @Test void fragmentsAllowReorderingAndIdenticalDuplicatesButRejectConflictsAndLoss() throws Exception {
        byte[] first = new byte[16384], last = new byte[] {42};
        var admission = new NavigationAccounting();
        try (var assembler = new NavigationFragmentAssembler(16385, 2, admission)) {
            assertFalse(assembler.accept(1, last));
            assertFalse(assembler.accept(1, last));
            assertThrows(IllegalStateException.class, assembler::finish);
            assertThrows(IllegalArgumentException.class, () -> assembler.accept(1, new byte[] {43}));
            assertThrows(IllegalArgumentException.class, () -> assembler.accept(0, last));
            assertTrue(assembler.accept(0, first));
            last[0] = 43;
            try (var assembled = assembler.finish()) {
                assertEquals(42, assembled.copy(16384, 1)[0]);
                assertEquals(16385, admission.usage().encodedBytes());
            }
        }
        assertEquals(0, admission.usage().encodedBytes());
        assertThrows(IllegalArgumentException.class, () ->
            new NavigationFragmentAssembler(Integer.MAX_VALUE, Integer.MAX_VALUE, admission));
    }
    @Test void snapshotCompilationReusesWalkabilityForSlabsHazardsAndDetachedGeometry(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) palette.set(x, 4, z, Blocks.STONE.defaultBlockState());
        palette.set(8, 5, 8, Blocks.OAK_SLAB.defaultBlockState());
        palette.set(7, 4, 8, Blocks.MAGMA_BLOCK.defaultBlockState());
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "graph", "Graph", "graph", new CircularPlayArea(8, 8, 4),
            new VerticalPlayBounds(0, 12), new PositionRegion(6.1, 5, 8.1, 0, 0, .2), List.of(), List.of(),
            net.methanium.veiled.config.model.GameConfigs.standard(), 7, null);
        var geometry = new CapturedMapGeometry(map, Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(palette)));
        palette.set(8, 5, 8, Blocks.BEDROCK.defaultBlockState());
        var graph = NavigationGraphCompiler.compile(geometry);
        assertTrue(graph.nodes().stream().anyMatch(node -> node.position().equals(new Vec3(6.1, 5, 8.1))));
        assertTrue(graph.nodes().stream().anyMatch(node -> node.position().equals(new Vec3(6, 5, 8))));
        assertTrue(graph.nodes().stream().anyMatch(node -> node.position().equals(new Vec3(8.5, 5.5, 8.5))));
        assertFalse(graph.nodes().stream().anyMatch(node -> node.position().equals(new Vec3(7.5, 5, 8.5))));
        var target = new PositionRegion(9, 5, 8, 0, 0, .2);
        var evaluator = new WalkabilityEvaluator(new NavigationCollisionSnapshot(geometry), .6, 1.8);
        var belowSlab = new Vec3(8.5, 5, 7.5);
        var onSlab = new Vec3(8.5, 5.5, 8.5);
        assertTrue(evaluator.walk(belowSlab, onSlab).isPresent(), "Lower slabs are walking steps");
        assertTrue(evaluator.walk(onSlab, belowSlab).isPresent(), "Lower slabs can be walked down");
        var slabNode = graph.nodes().stream().filter(node -> node.position().equals(onSlab)).findFirst().orElseThrow();
        var floorNode = graph.nodes().stream().filter(node -> node.position().equals(belowSlab)).findFirst().orElseThrow();
        assertTrue(graph.adjacency().get(floorNode.id()).stream().anyMatch(edge -> edge.to() == slabNode.id()
            && edge.traversal() == TraversalType.WALK));
        assertTrue(graph.adjacency().get(slabNode.id()).stream().anyMatch(edge -> edge.to() == floorNode.id()
            && edge.traversal() == TraversalType.WALK));
        var route = new NavigationGraphPathfinder().find(graph, new NavigationAccessSnapshot(1, true, Set.of()), new Vec3(6, 5, 8), target);
        assertFalse(route.waypoints().isEmpty());
        assertTrue(evaluator.valid(route, route.waypoints().getFirst()));
        assertPagedParity(geometry, graph, root.resolve("navigation.bin"));
    }

    @Test void sparseGapCandidatesReachLowerPlatformsAndExactAnchors() {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int z = 7; z <= 9; z++) {
            for (int x = 5; x <= 6; x++) palette.set(x, 6, z, Blocks.STONE.defaultBlockState());
            for (int x = 10; x <= 11; x++) palette.set(x, 4, z, Blocks.STONE.defaultBlockState());
        }
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "gap", "Gap", "gap", new CircularPlayArea(8, 8, 5),
            new VerticalPlayBounds(0, 12), null, List.of(), List.of(),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1, null);
        var geometry = new CapturedMapGeometry(map, Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(palette)));
        var from = new Vec3(7, 7, 8.5);
        var lower = new Vec3(10, 5, 8.5);
        var exact = new Vec3(9.9, 5, 8.5);
        var evaluator = new WalkabilityEvaluator(new NavigationCollisionSnapshot(geometry), .6, 1.8);
        assertTrue(evaluator.jump(from, lower).isPresent());
        assertFalse(hasJump(NavigationGraphCompiler.compile(geometry), from, lower));

        var anchors = new NavigationSamplingAnchors(Set.of(new NavigationSamplingAnchors.Anchor(exact.x, exact.z)));
        var profile = NavigationMovementProfile.V6;
        var current = NavigationGraphCompiler.compile(geometry, null, anchors, profile, () -> {}).graph();
        assertTrue(hasJump(current, from, lower));
        assertTrue(hasJump(current, from, exact));
        assertFalse(hasJump(current, lower, from));

        palette.set(8, 9, 8, Blocks.STONE.defaultBlockState());
        var obstructed = new CapturedMapGeometry(map, Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(palette)));
        var blocked = NavigationGraphCompiler.compile(obstructed, null, anchors, profile, () -> {}).graph();
        assertFalse(hasJump(blocked, from, lower));
    }

    @Test void wholeGraphAdmissionDistinguishesBusyFromOversize() throws Exception {
        var accounting = new NavigationAccounting();
        try (var occupied = new NavigationFragmentAssembler(8, 1, accounting, 12)) {
            var busy = assertThrows(NavigationCapacityException.class,
                () -> new NavigationFragmentAssembler(8, 1, accounting, 12));
            assertEquals(NavigationCapacityException.Reason.BUSY, busy.reason());
            assertEquals(8, accounting.usage().encodedBytes());
        }
        try (var released = new NavigationFragmentAssembler(8, 1, accounting, 12)) {
            assertEquals(8, accounting.usage().encodedBytes());
        }
        var oversize = assertThrows(NavigationCapacityException.class,
            () -> new NavigationFragmentAssembler(13, 1, accounting, 12));
        assertEquals(NavigationCapacityException.Reason.EXCEEDS_LIMIT, oversize.reason());
        assertEquals(0, accounting.usage().encodedBytes());
    }

    private static boolean hasJump(NavigationGraph graph, Vec3 from, Vec3 to) {
        var source = graph.nodes().stream().filter(node -> node.position().equals(from)).findFirst().orElseThrow();
        return graph.adjacency().get(source.id()).stream().anyMatch(edge ->
            edge.traversal() == TraversalType.JUMP && graph.nodes().get(edge.to()).position().equals(to));
    }

    private static void assertPagedParity(CapturedMapGeometry geometry, NavigationGraph legacy, java.nio.file.Path path) throws Exception {
        record Point(Vec3 position, NavigationNodeKind kind) {}
        record Arc(Point target, TraversalType traversal, double cost, List<Vec3> passage, List<BlockPos> doors) {}
        PagedNavigationCompiler.compile(geometry, path, () -> {});
        try (var artifact = PagedNavigationFile.open(path, () -> {})) {
            assertEquals(legacy.nodes().size(), artifact.totals().nodes());
            assertEquals(legacy.adjacency().stream().mapToLong(List::size).sum(), artifact.totals().edges());
            assertTrue(artifact.totals().pages() > 1);
            var pages = new HashMap<NavigationPageId, NavigationPage>();
            var nodes = new HashMap<Point, NavigationPage.Node>();
            for (var id : legacy.nodes().stream().map(node -> NavigationPageId.containing(node.position())).distinct().toList()) {
                var page = artifact.page(id, () -> {});
                pages.put(id, page);
                for (var node : page.nodes()) nodes.put(new Point(node.geometry().position(), node.geometry().kind()), node);
            }

            for (var node : legacy.nodes()) {
                var expected = new HashSet<Arc>();
                for (var edge : legacy.adjacency().get(node.id())) {
                    var target = legacy.nodes().get(edge.to());
                    expected.add(new Arc(new Point(target.position(), target.kind()), edge.traversal(),
                        edge.cost(), edge.passage(), edge.portals().stream().map(legacy.portals()::get).toList()));
                }
                var actual = new HashSet<Arc>();
                for (var arc : nodes.get(new Point(node.position(), node.kind())).outgoing()) {
                    var target = pages.get(arc.target().page()).nodes().get(arc.target().localId()).geometry();
                    actual.add(new Arc(new Point(target.position(), target.kind()), arc.traversal(), arc.cost(), arc.passage(), arc.portals()));
                }
                assertEquals(expected, actual, () -> node.position().toString());
            }
        }
    }

    @Test void openTrapdoorPanelsUnderStairsRemainWallsBesideAnOpenableDoorway() {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) palette.set(x, 4, z, Blocks.STONE.defaultBlockState());
        for (int x = 7; x <= 9; x++) {
            palette.set(x, 7, 8, Blocks.OAK_STAIRS.defaultBlockState());
            for (int y = 5; y <= 6; y++) {
                var state = x == 8 ? Blocks.OAK_DOOR.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.DoorBlock.HALF, y == 5
                        ? net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER
                        : net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER)
                    : Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(net.minecraft.world.level.block.TrapDoorBlock.OPEN, true)
                        .setValue(net.minecraft.world.level.block.TrapDoorBlock.FACING, net.minecraft.core.Direction.NORTH);
                palette.set(x, y, 8, state);
            }
        }
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "trapdoor-frame", "Trapdoor frame", "trapdoor-frame", new CircularPlayArea(8, 8, 5),
            new VerticalPlayBounds(0, 12), null, List.of(), List.of(), net.methanium.veiled.config.model.GameConfigs.standard(), 1, null);
        var geometry = new CapturedMapGeometry(map, Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(palette)));
        var evaluator = new WalkabilityEvaluator(new NavigationCollisionSnapshot(geometry), .6, 1.8);
        assertTrue(evaluator.walk(new Vec3(8.5, 5, 7.5), new Vec3(8.5, 5, 9.5)).isPresent());
        for (double x : new double[]{7.5, 9.5}) {
            assertTrue(evaluator.walk(new Vec3(x, 5, 7.5), new Vec3(x, 5, 9.5)).isEmpty());
            assertTrue(evaluator.jump(new Vec3(x, 5, 7.5), new Vec3(x, 5, 9.5)).isEmpty());
        }
    }

    @Test void surfaceDiscoveryMatchesFullColumnsAcrossPartialBlocksFloorsAndAreaBoundary() {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) palette.set(x, 1, z, Blocks.STONE.defaultBlockState());
        var shapes = List.of(Blocks.OAK_SLAB, Blocks.OAK_STAIRS, Blocks.OAK_FENCE, Blocks.COBBLESTONE_WALL,
            Blocks.OAK_DOOR, Blocks.MAGMA_BLOCK, Blocks.CACTUS, Blocks.SNOW, Blocks.OAK_TRAPDOOR);
        for (int x = 3; x < 12; x++) palette.set(x, 2, 8, shapes.get(x - 3).defaultBlockState());
        for (int x = 5; x < 10; x++) for (int z = 5; z < 7; z++) palette.set(x, 7, z, Blocks.STONE.defaultBlockState());
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "parity", "Parity", "parity", new CircularPlayArea(8, 8, 7),
            new VerticalPlayBounds(0, 14), null, List.of(), List.of(), net.methanium.veiled.config.model.GameConfigs.standard(), 1, null);
        var geometry = new CapturedMapGeometry(map, Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(palette)));
        var world = new NavigationCollisionSnapshot(geometry);
        var evaluator = new WalkabilityEvaluator(world, .6, 1.8);
        var boundary = net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance.compile(map.playArea());
        var candidates = NavigationSurfaceScanner.scan(geometry, world, boundary);
        var actual = new HashSet<Vec3>();
        for (long key : candidates.keys()) for (double y : candidates.heights(key)) {
            var point = new Vec3(NavigationSampling.x(key), y, NavigationSampling.z(key));
            if (evaluator.standing(point)) actual.add(point);
        }
        var expected = new HashSet<Vec3>();
        for (int x = 2; x <= 30; x++) for (int z = 2; z <= 30; z++)
            if (boundary.contains(new net.methanium.veiled.position.boundary.BoundaryBox(
                    x / 2.0 - .3, z / 2.0 - .3, x / 2.0 + .3, z / 2.0 + .3))) expected.addAll(evaluator.landings(x / 2.0, z / 2.0, .01, 13.19));
        assertEquals(expected, actual);
        assertTrue(actual.stream().anyMatch(point -> point.y == 8));
    }

    @Test void storedArtifactTransferPreservesBytesAndDoesNotExposeBackingStorage(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        var store = new NavigationArtifactStore(root);
        var graph = simple(); store.save("village", graph.revision(), graph);
        byte[] original = java.nio.file.Files.readAllBytes(store.path("village", graph.revision()));
        var accounting = new NavigationAccounting();
        try (var source = store.loadSource("village", graph.revision(), List.of(), accounting, () -> {}, null);
             var worker = new net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor()) {
            var transfer = new NavigationTransferData(source, worker, accounting);
            try (var fragment = transfer.prefetch(0).completion().join()) {
                fragment.bytes()[0] ^= 1;
                assertArrayEquals(java.util.Arrays.copyOf(original, fragment.length()), fragment.bytes());
                assertEquals(fragment.length(), accounting.usage().encodedBytes());
            }
            var assembled = new java.io.ByteArrayOutputStream();
            for (int i = 0; i < transfer.fragments(); i++) {
                try (var fragment = transfer.prefetch(i).completion().join()) {
                    assembled.write(fragment.bytes());
                }
            }
            assertArrayEquals(original, assembled.toByteArray());
            assertEquals(NavigationArtifactCodec.hash(original), transfer.hash());
            assertEquals(new NavigationAccounting.Usage(0, 0, 0), accounting.usage());
            try (var decoded = NavigationArtifactCodec.decode(assembled.toByteArray())) {
                assertEquals(graph, decoded.graph());
            }
        }
    }
}
