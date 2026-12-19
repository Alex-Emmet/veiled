package net.methanium.veiled.infrastructure.navigation.compilation;

import static net.methanium.veiled.infrastructure.navigation.compilation.PathCompilerFixtures.point;
import static net.methanium.veiled.infrastructure.navigation.compilation.PathCompilerFixtures.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Connection;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Terminal;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.PathGraphAccess;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Cell;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PathNetworkCompilerTest {
    private record Compilation(CompiledPathNetwork network, List<ValidationIssue> issues) {}

    @TempDir Path root;

    @BeforeAll static void bootstrap() {
        AcousticClassifierTest.loadActualClassificationTags();
    }

    @Test void certifiedPhysicalStageRetainsValidatedWalkSegmentsThroughItsSpoolAndPages() throws Exception {
        var captured = geometry(PathNetworkDefinition.EMPTY, null, floor());
        var stage = root.resolve("certified.bin");
        Runnable checkpoint = () -> {};
        var profile = NavigationMovementProfile.V6;
        var identity = ShardedPhysicalCompiler.compileCertified(captured, stage, null, profile, checkpoint);
        try (var physical = ShardedNavigationFile.open(stage, identity, checkpoint)) {
            var pages = new CompilationNavigationPages(physical, checkpoint);
            var from = pages.exactGround(new Vec3(8.5, 5, 8.5));
            var target = new Vec3(9, 5, 8.5);
            var arcs = pages.outgoing(Objects.requireNonNull(from), 0).entries();
            var walk = arcs.stream().filter(arc -> arc.traversal() == TraversalType.WALK
                && arc.passage().getLast().equals(target)).findFirst().orElseThrow();
            assertEquals(List.of(target), walk.passage());
            assertEquals(profile, walk.motion().profile());
            assertEquals(List.of(new Vec3(8.625, 5, 8.5), new Vec3(8.75, 5, 8.5),
                new Vec3(8.875, 5, 8.5), target), walk.motion().ends());
        }
    }

    @Test void stagesDensePhysicalAdjacencyFromRealSampledAnchors() throws Exception {
        var points = java.util.stream.IntStream.range(0, 260)
            .mapToObj(index -> point(index + 1, 8.125 + index / 20 * .03, 5, 8.125 + index % 20 * .03)).toList();
        var captured = geometry(new PathNetworkDefinition(points, List.of()), null, floor());
        var store = new NavigationArtifactStore(root);
        Runnable checkpoint = () -> {};
        try (var stage = store.prepareShardedPhysical(captured, checkpoint); var physical = stage.open(checkpoint)) {
            assertEquals(captured.definition().artifactRevision(), stage.revision());
            var first = points.getFirst();
            var origin = new Vec3(first.x(), first.y(), first.z());
            var coordinate = NavigationPageId.containing(origin);
            var key = ShardedNavigationPage.Key.nodes(coordinate, 0);
            var shard = assertInstanceOf(ShardedNavigationPage.Nodes.class, physical.read(key, checkpoint));
            var node = shard.entries().stream().filter(entry -> entry.geometry().position().equals(origin)).findFirst().orElseThrow();
            assertTrue(node.outgoing() > ShardedNavigationPage.ADJACENCY_PER_PAGE);
            assertTrue(node.incoming() > ShardedNavigationPage.ADJACENCY_PER_PAGE);
            var ref = new NavigationNodeRef(coordinate, node.geometry().id());
            var arc = physical.arc(new PhysicalArcRef(ref, ShardedNavigationPage.ADJACENCY_PER_PAGE), checkpoint);
            assertEquals(origin, arc.source().position());
            assertEquals(physical.node(arc.geometry().target(), checkpoint).geometry().position(), arc.geometry().passage().getLast());
        }
        try (var staging = java.nio.file.Files.list(root.resolve(".staging"))) {
            assertEquals(0, staging.count());
        }
    }

    @Test void preservesAuthoredBendAndBindsNonLatticeFeetExactly() throws Exception {
        var first = point(1, 6.125, 5, 7.125);
        var bend = point(2, 6.125, 5, 10.125);
        var last = point(3, 8.875, 5, 10.125);
        var source = new PathNetworkDefinition(List.of(first, bend, last), List.of(
            new PathLink(new UUID(0, 4), first.id(), bend.id(), PathLink.Direction.BOTH),
            new PathLink(new UUID(0, 5), bend.id(), last.id(), PathLink.Direction.FORWARD)));
        var target = region(last.x(), last.y(), last.z(), .2, .1);
        var geometry = geometry(source, target, floor());
        try (var physical = buildPhysical(geometry)) {
            var result = compile(geometry, physical);
            var network = result.network();
            assertEquals(List.of(), result.issues());
            assertEquals(3, network.connections().size());
            var firstRoute = network.connections().stream().filter(route -> route.fromId().equals(first.id())).findFirst().orElseThrow();
            assertEquals(bend.id(), firstRoute.toId());
            assertEquals(new Vec3(bend.x(), bend.y(), bend.z()), firstRoute.pieces().getLast().to());
            assertFalse(network.connections().stream().anyMatch(route -> route.fromId().equals(last.id())));

            for (var point : network.points()) {
                var bound = physical.page(point.binding().page(), () -> {}).nodes().get(point.binding().localId()).geometry();
                assertEquals(NavigationNodeKind.GROUND, bound.kind());
                assertEquals(point.position(), bound.position());
            }
            var exact = network.terminals().stream().filter(terminal -> terminal.pointId().equals(last.id())).findFirst().orElseThrow();
            assertEquals(DestinationKey.of(target), exact.destination());
            assertEquals(0, exact.cost());
            assertTrue(exact.pieces().isEmpty());
            assertEquals(1, network.terminals().size());
        }
    }

    @Test void aBlockedChordCompilesAndSealsAPhysicalDetour() throws Exception {
        var first = point(1, 5.5, 5, 8.5);
        var second = point(2, 11.5, 5, 8.5);
        var link = new PathLink(new UUID(0, 3), first.id(), second.id(), PathLink.Direction.FORWARD);
        var palette = floor();
        palette.set(8, 5, 8, Blocks.STONE.defaultBlockState());
        palette.set(8, 6, 8, Blocks.STONE.defaultBlockState());
        var target = region(second.x(), second.y(), second.z(), .2, .1);
        var geometry = geometry(new PathNetworkDefinition(List.of(first, second), List.of(link)), target, palette);
        var store = new NavigationArtifactStore(root);
        try (var staged = store.prepare(geometry, () -> {});
                var preview = staged.readPathPreview(() -> {})) {
            var start = new Vec3(first.x(), first.y(), first.z());
            var end = new Vec3(second.x(), second.y(), second.z());
            var cell = Cell.containing(start);
            var route = new ArrayList<Piece>();
            for (long sequence = 0;; sequence++) {
                var page = preview.read(cell, sequence);
                route.addAll(page.pieces().stream().filter(piece -> piece.destination() == null).toList());
                if (!page.more()) break;
            }
            assertTrue(route.stream().allMatch(piece -> piece.linkId().equals(link.id()) && piece.fromId().equals(first.id())));
            assertEquals(start, route.getFirst().vertices().getFirst());
            assertEquals(end, route.getLast().vertices().getLast());
            assertTrue(route.stream().flatMap(piece -> piece.vertices().stream()).anyMatch(position -> position.z != first.z()));
            store.save(geometry.definition().worldTemplateId(), geometry.definition().artifactRevision(), staged);
        }
        var definition = geometry.definition();
        try (var physical = PagedNavigationFile.open(store.path(definition.worldTemplateId(), definition.artifactRevision()), () -> {})) {
            physical.validatePaths(NavigationValidationInput.from(definition), () -> {});
            var outgoing = assertInstanceOf(RoadIndex.Outgoing.class, physical.road(new RoadAssetKey.Outgoing(first.id(), 0), () -> {}));
            var route = outgoing.routes().getFirst();
            var pieces = new ArrayList<CompiledPathPiece>();
            for (long i = 0; i < route.chunks(); i++) {
                var key = new RoadAssetKey.Geometry(route.id(), i);
                pieces.addAll(assertInstanceOf(RoadIndex.Geometry.class, physical.road(key, () -> {})).pieces());
            }
            assertEquals(new Vec3(first.x(), first.y(), first.z()), pieces.getFirst().from());
            assertEquals(new Vec3(second.x(), second.y(), second.z()), pieces.getLast().to());
            assertTrue(pieces.stream().flatMap(piece -> piece.passage().stream()).anyMatch(position -> position.z != first.z()));
            var origin = pieces.getFirst().from();
            var planner = new PathJourneyPlanner(pathAssets(physical), physicalPages(physical), target, origin, false,
                new NavigationSeedGeometry(new NavigationObstacles(List.of(new AABB(0, 4, 0, 16, 5, 16))),
                    Set.of(), Set.of(), Set.of(), Set.of(ChunkPos.pack(0, 0))), null, Set.of());
            try {
                var window = assertInstanceOf(PathJourneyPlanner.Result.Ready.class,
                    planner.advance(2_048, null)).window();
                assertEquals(origin, window.route().waypoints().getFirst());
                assertEquals(pieces.getLast().to(), window.route().waypoints().getLast());
                assertTrue(window.route().waypoints().stream().anyMatch(position -> position.z != first.z()));
            } finally {
                planner.retire().join();
            }
        }
    }

    @Test void disconnectedExactPointsReportTheDirectedLink() throws Exception {
        var first = point(1, 5.5, 5, 8.5);
        var second = point(2, 11.5, 5, 8.5);
        var link = new PathLink(new UUID(0, 3), first.id(), second.id(), PathLink.Direction.FORWARD);
        var palette = floor();
        for (int y = 5; y < 12; y++) {
            for (int z = 0; z < 16; z++) palette.set(8, y, z, Blocks.STONE.defaultBlockState());
        }
        var geometry = geometry(new PathNetworkDefinition(List.of(first, second), List.of(link)), null, palette);
        var issue = failureFrom(geometry);
        assertEquals("map.paths.unreachable_connection", issue.code());
        assertEquals(new PathIssueSubject.Link(link.id()), issue.pathSubject());
    }

    @Test void stairPassagePreservesSupportedHeightInBothDirections() throws Exception {
        var palette = floor();
        palette.set(8, 5, 8, Blocks.OAK_SLAB.defaultBlockState());
        var ground = point(1, 8.5, 5, 7.5);
        var slab = point(2, 8.5, 5.5, 8.5);
        var link = new PathLink(new UUID(0, 3), ground.id(), slab.id(), PathLink.Direction.BOTH);
        var geometry = geometry(new PathNetworkDefinition(List.of(ground, slab), List.of(link)), null, palette);
        try (var physical = buildPhysical(geometry)) {
            var routes = compile(geometry, physical).network().connections();
            var up = routes.getFirst().pieces();
            var down = routes.getLast().pieces();
            assertEquals(new Vec3(slab.x(), slab.y(), slab.z()), up.getLast().to());
            assertEquals(new Vec3(ground.x(), ground.y(), ground.z()), down.getLast().to());
            assertTrue(up.stream().flatMap(piece -> piece.passage().stream()).anyMatch(position -> position.y > ground.y()));
        }
    }

    @Test void automaticExitUsesPhysicalCostThenMarkerIdAndReportsDirectedCoverage() throws Exception {
        var left = point(1, 7.5, 5, 8.5);
        var right = point(2, 9.5, 5, 8.5);
        var link = new PathLink(new UUID(0, 3), left.id(), right.id(), PathLink.Direction.FORWARD);
        var source = new PathNetworkDefinition(List.of(right, left), List.of(link));
        var target = region(8.5, 5, 8.5, .1, .1);
        var geometry = geometry(source, target, floor());
        try (var physical = buildPhysical(geometry)) {
            var compiled = compile(geometry, physical);
            assertEquals(1, compiled.network().terminals().size());
            var exit = compiled.network().terminals().getFirst();
            assertEquals(left.id(), exit.pointId());
            assertEquals(1, exit.cost());
            assertEquals(1, compiled.issues().size());
            assertEquals("map.paths.unreachable_exit", compiled.issues().getFirst().code());
            assertEquals(new PathIssueSubject.Point(right.id()), compiled.issues().getFirst().pathSubject());
        }
    }

    @Test void automaticApproachesKeepAnInsidePointAndAReachableOutsidePoint() throws Exception {
        var outside = point(1, 7.5, 5, 8.5);
        var inside = point(2, 9.5, 5, 8.5);
        var link = new PathLink(new UUID(0, 3), outside.id(), inside.id(), PathLink.Direction.FORWARD);
        var source = new PathNetworkDefinition(List.of(outside, inside), List.of(link));
        var target = region(inside.x(), inside.y(), inside.z(), .1, .1);
        var geometry = geometry(source, target, floor());
        try (var physical = buildPhysical(geometry)) {
            var compiled = compile(geometry, physical, PagedNavigationFile.ALL_APPROACHES_FORMAT);
            assertEquals(Map.of(inside.id(), 0.0, outside.id(), 2.0),
                compiled.network().terminals().stream().collect(java.util.stream.Collectors.toMap(Terminal::pointId, Terminal::cost)));
            assertEquals(List.of(), compiled.issues());
        }
    }

    @Test void explicitApproachesReplaceAutomaticSelectionAndSealEveryApproval() throws Exception {
        var left = point(1, 7.5, 5, 8.5);
        var closest = point(2, 8.5, 5, 8.5);
        var right = point(3, 9.5, 5, 8.5);
        var target = region(closest.x(), closest.y(), closest.z(), .1, .1);
        var destination = DestinationKey.of(target);
        var paths = new PathNetworkDefinition(List.of(left, closest, right), List.of())
            .setBinding(destination, List.of(right.id(), left.id()));
        var captured = geometry(paths, target, floor());
        var map = captured.definition();
        var store = new NavigationArtifactStore(root);
        try (var staged = store.prepare(captured, () -> {})) {
            store.save(map.worldTemplateId(), map.artifactRevision(), staged);
        }
        try (var physical = PagedNavigationFile.open(store.path(map.worldTemplateId(), map.artifactRevision()), () -> {})) {
            physical.validatePaths(NavigationValidationInput.from(map), () -> {});
            for (var point : List.of(left, right)) {
                var key = new RoadAssetKey.Approach(point.id(), destination);
                var approach = assertInstanceOf(RoadIndex.Approach.class, physical.road(key, () -> {}));
                assertEquals(point.id(), approach.route().fromId());
            }
            assertInstanceOf(RoadIndex.Absent.class, physical.road(new RoadAssetKey.Approach(closest.id(), destination), () -> {}));
        }
    }

    @Test void anApprovedApproachEndsAtAStandingPoseAwayFromAnObstructedCenter() throws Exception {
        var marker = point(1, 6.5, 5, 8.5);
        var target = region(8.5, 5, 8.5, 1.8, .1);
        var key = DestinationKey.of(target);
        var paths = new PathNetworkDefinition(List.of(marker), List.of()).setBinding(key, List.of(marker.id()));
        var palette = floor();
        palette.set(8, 5, 8, Blocks.STONE.defaultBlockState());
        palette.set(8, 6, 8, Blocks.STONE.defaultBlockState());
        var captured = geometry(paths, target, palette);

        var store = new NavigationArtifactStore(root);
        try (var staged = store.prepare(captured, () -> {}); var preview = staged.readPathPreview(() -> {})) {
            var cell = Cell.containing(new Vec3(marker.x(), marker.y(), marker.z()));
            var terminal = preview.read(cell, 0).pieces().stream()
                .filter(piece -> key.equals(piece.destination()) && marker.id().equals(piece.fromId()))
                .filter(piece -> piece.index() == piece.total() - 1).findFirst().orElseThrow();
            var endpoint = terminal.vertices().getLast();
            assertTrue(target.target().contains(endpoint.x, endpoint.y, endpoint.z));
            assertTrue(Math.abs(endpoint.x - target.x()) > .5);
            assertEquals(5.0, endpoint.y);
        }
    }

    @Test void explicitApproachAcrossADisconnectedFloorReportsItsDestination() throws Exception {
        var marker = point(1, 4.5, 5, 8.5);
        var connected = point(2, 4.5, 5, 7.5);
        var link = new PathLink(new UUID(0, 3), marker.id(), connected.id(), PathLink.Direction.BOTH);
        var target = region(11.5, 5, 8.5, .1, .1);
        var key = DestinationKey.of(target);
        var paths = new PathNetworkDefinition(List.of(marker, connected), List.of(link)).setBinding(key, List.of(marker.id()));
        var palette = floor();
        for (int x = 6; x < 10; x++) {
            for (int z = 0; z < 16; z++) palette.set(x, 4, z, Blocks.AIR.defaultBlockState());
        }
        var issue = failureFrom(geometry(paths, target, palette));
        assertEquals("map.paths.binding_unreachable_point", issue.code());
        assertEquals(new PathIssueSubject.Binding(key), issue.pathSubject());
    }

    @Test void removingTheLastBoundMarkerLeavesAnInvalidExplicitBinding() throws Exception {
        var marker = point(1, 8.5, 5, 8.5);
        var target = region(marker.x(), marker.y(), marker.z(), .1, .1);
        var destination = DestinationKey.of(target);
        var paths = new PathNetworkDefinition(List.of(marker), List.of())
            .setBinding(destination, List.of(marker.id())).withoutPoint(marker.id());
        var issue = failureFrom(geometry(paths, target, floor()));
        assertEquals("map.paths.binding_missing_points", issue.code());
        assertEquals(new PathIssueSubject.Binding(destination), issue.pathSubject());
    }

    @Test void anEmptyExplicitPolicyBlocksPublicationEvenWithoutPathPoints() throws Exception {
        var target = region(8.5, 5, 8.5, .1, .1);
        var destination = DestinationKey.of(target);
        var paths = PathNetworkDefinition.EMPTY.setBinding(destination, List.of());

        var issue = failureFrom(geometry(paths, target, floor()));
        assertEquals("map.paths.binding_empty", issue.code());
        assertEquals(new PathIssueSubject.Binding(destination), issue.pathSubject());
    }

    @Test void adjacentCompileWindowsAgreeOnExactPointReferences() throws Exception {
        var near = point(1, 15.625, 5, 8.125);
        var far = point(2, 16.125, 5, 8.125);
        var source = new PathNetworkDefinition(List.of(near, far), List.of(
            new PathLink(new UUID(0, 3), near.id(), far.id(), PathLink.Direction.BOTH)));
        var definition = definition(source, null, new CircularPlayArea(16, 8, 4));
        var palette = new AcousticSectionSnapshot(floor());
        var geometry = new CapturedMapGeometry(definition,
            Map.of(SectionPos.asLong(0, 0, 0), palette, SectionPos.asLong(1, 0, 0), palette));
        try (var physical = buildPhysical(geometry)) {
            var network = compile(geometry, physical).network();
            var first = network.points().getFirst().binding();
            var second = network.points().getLast().binding();
            assertEquals(3, first.page().x());
            assertEquals(4, second.page().x());
            assertArc(physical, first, second);
            assertArc(physical, second, first);
        }
    }

    @Test void aPointInTheAirCannotBindToGroundUnderIt() throws Exception {
        var point = point(1, 8.25, 7.5, 8.25);
        var geometry = geometry(new PathNetworkDefinition(List.of(point), List.of()), null, floor());
        var issue = failureFrom(geometry);
        assertEquals("map.paths.unsupported_point", issue.code());
        assertEquals(new PathIssueSubject.Point(point.id()), issue.pathSubject());
    }

    @Test void pieceGeometryCannotExceedOneShortPhysicalTraversal() {
        assertThrows(IllegalArgumentException.class,
            () -> new CompiledPathPiece(Vec3.ZERO, TraversalType.WALK, 17, List.of(new Vec3(17, 0, 0)), List.of()));
    }

    @Test void stagedPublicationSealsCompiledPathsAndKeepsCoverageWarnings() throws Exception {
        var start = point(1, 7.5, 5, 8.5);
        var end = point(2, 8.5, 5, 8.5);
        var isolated = point(3, 9.5, 5, 8.5);
        var paths = new PathNetworkDefinition(List.of(start, end, isolated), List.of(
            new PathLink(new UUID(0, 4), start.id(), end.id(), PathLink.Direction.FORWARD)));
        var captured = geometry(paths, null, floor());
        var map = captured.definition();
        var store = new NavigationArtifactStore(root);
        try (var staged = store.prepare(captured, () -> {})) {
            assertEquals(1, staged.issues().size());
            assertEquals("map.paths.isolated_point", staged.issues().getFirst().code());
            assertEquals(new PathIssueSubject.Point(isolated.id()), staged.issues().getFirst().pathSubject());
            store.save(map.worldTemplateId(), map.artifactRevision(), staged);
        }
        var metadata = store.validate(map.worldTemplateId(), map.artifactRevision(), NavigationValidationInput.from(map), () -> {});
        assertEquals(PagedNavigationFile.SHARDED_ROUTED_FORMAT, metadata.formatVersion());
        assertThrows(InvalidNavigationArtifactException.class,
            () -> store.validate(map.worldTemplateId(), map.artifactRevision(), List.of(), () -> {}));
    }

    private static PathGraphAccess pathAssets(PagedNavigationFile physical) {
        return new PagedRoadTestAssets() {
            @Override public boolean hasCatalogue() { return true; }

            @Override public Asset<RoadIndex.Page> page(RoadAssetKey key) {
                try {
                    return new Asset.Available<>(PagedNavigationFile.receiveRoad(physical.header(), key,
                        physical.transferPath(key, () -> {}), () -> {}));
                } catch (IOException failure) {
                    return new Asset.Failed<>(failure);
                }
            }
        };
    }

    private static NavigationGraphAccess physicalPages(PagedNavigationFile physical) {
        var accounting = new NavigationAccounting();
        return new NavigationGraphAccess.Sharded() {
            @Override public NavigationArtifactIdentity identity() { return physical.identity(); }

            @Override public NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
                try {
                    var received = PagedNavigationFile.receive(physical.header(), key, physical.transfer(key, () -> {}), () -> {});
                    return received.lookup(accounting);
                } catch (IOException failure) {
                    return new NavigationPageLookup.Failed(key.coordinate(), failure);
                }
            }
        };
    }

    private ValidationIssue failureFrom(CapturedMapGeometry geometry) throws Exception {
        try (var physical = buildPhysical(geometry)) {
            var failure = assertThrows(MapCompilationException.class, () -> compile(geometry, physical));
            return failure.issues().getFirst();
        }
    }

    private PagedNavigationFile buildPhysical(CapturedMapGeometry geometry) throws Exception {
        var path = root.resolve("physical.bin");
        PagedNavigationCompiler.compile(geometry, path, () -> {});
        return PagedNavigationFile.open(path, () -> {});
    }

    private static Compilation compile(CapturedMapGeometry geometry, PagedNavigationFile physical) throws IOException {
        return compile(geometry, physical, PagedNavigationFile.FORMAT_VERSION);
    }

    private static Compilation compile(CapturedMapGeometry geometry, PagedNavigationFile physical, int format) throws IOException {
        var points = new ArrayList<Point>();
        var connections = new ArrayList<Connection>();
        var terminals = new ArrayList<Terminal>();
        var issues = PathNetworkCompiler.compileTo(geometry, physical, Path.of(System.getProperty("java.io.tmpdir")), format,
            () -> {}, new PathNetworkCompiler.Output() {
            @Override public void points(List<Point> bound) { points.addAll(bound); }
            @Override public void connection(Connection compiled) { connections.add(compiled); }
            @Override public void terminal(Terminal compiled) { terminals.add(compiled); }
        });
        return new Compilation(new CompiledPathNetwork(points, connections, terminals), issues);
    }

    private static void assertArc(PagedNavigationFile physical, NavigationNodeRef from, NavigationNodeRef to) throws Exception {
        var source = physical.page(from.page(), () -> {}).nodes().get(from.localId());
        assertTrue(source.outgoing().stream().anyMatch(arc -> arc.target().equals(to)));
        var target = physical.page(to.page(), () -> {}).nodes().get(to.localId());
        assertTrue(target.incoming().contains(from));
    }

    private static PalettedContainer<BlockState> floor() {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) palette.set(x, 4, z, Blocks.STONE.defaultBlockState());
        }
        return palette;
    }

    private static CapturedMapGeometry geometry(PathNetworkDefinition paths, PositionRegion target, PalettedContainer<BlockState> palette) {
        var definition = definition(paths, target, new CircularPlayArea(8, 8, 5));
        return new CapturedMapGeometry(definition, Map.of(SectionPos.asLong(0, 0, 0), new AcousticSectionSnapshot(palette)));
    }

    private static MapDefinition definition(PathNetworkDefinition paths, PositionRegion target, CircularPlayArea area) {
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "paths", "Paths", "paths", area,
            new VerticalPlayBounds(0, 12), target, List.of(), List.of(), GameConfigs.standard(), 1,
            null, null, 1, MapKind.MATCH, SpatialMetadata.EMPTY, null, paths);
    }
}
