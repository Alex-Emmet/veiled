package net.methanium.veiled.infrastructure.navigation.compilation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Connection;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Terminal;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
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
            assertTrue(firstRoute.pieces().stream().allMatch(piece -> piece.to().x == bend.x()));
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
            var compiled = network.terminals().stream().filter(terminal -> terminal.pointId().equals(first.id())).findFirst().orElseThrow();
            assertFalse(compiled.pieces().isEmpty());
            var endpoint = compiled.pieces().getLast().to();
            assertTrue(target.target().contains(endpoint.x, endpoint.y, endpoint.z));
        }
    }

    @Test void aBlockedLineFailsEvenThoughTerrainAllowsADetour() throws Exception {
        var first = point(1, 5.5, 5, 8.5);
        var second = point(2, 11.5, 5, 8.5);
        var link = new PathLink(new UUID(0, 3), first.id(), second.id(), PathLink.Direction.FORWARD);
        var palette = floor();
        palette.set(8, 5, 8, Blocks.STONE.defaultBlockState());
        palette.set(8, 6, 8, Blocks.STONE.defaultBlockState());
        var geometry = geometry(new PathNetworkDefinition(List.of(first, second), List.of(link)), null, palette);
        var issue = failureFrom(geometry);
        assertEquals(new PathIssueSubject.Link(link.id()), issue.pathSubject());
        assertTrue(issue.location().x() >= 7 && issue.location().x() <= 8);
    }

    @Test void stairPassagePreservesSupportedHeightInBothDirections() {
        var palette = floor();
        palette.set(8, 5, 8, Blocks.OAK_SLAB.defaultBlockState());
        var geometry = geometry(PathNetworkDefinition.EMPTY, null, palette);
        var tracer = new WalkingPathTracer(geometry);
        var ground = new Vec3(8.5, 5, 7.5);
        var slab = new Vec3(8.5, 5.5, 8.5);
        var up = tracer.trace(ground, slab, () -> {});
        var down = tracer.trace(slab, ground, () -> {});
        assertTrue(up.stream().map(CompiledPathPiece::to).anyMatch(position -> position.y > ground.y));
        assertEquals(slab, up.getLast().to());
        assertEquals(ground, down.getLast().to());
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
        assertEquals(PagedNavigationFile.FORMAT_VERSION, metadata.formatVersion());
        assertThrows(InvalidNavigationArtifactException.class,
            () -> store.validate(map.worldTemplateId(), map.artifactRevision(), List.of(), () -> {}));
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
        var points = new ArrayList<Point>();
        var connections = new ArrayList<Connection>();
        var terminals = new ArrayList<Terminal>();
        var issues = PathNetworkCompiler.compileTo(geometry, physical, () -> {}, new PathNetworkCompiler.Output() {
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

    private static PathPoint point(long id, double x, double y, double z) {
        return new PathPoint(new UUID(0, id), x, y, z);
    }

    private static PositionRegion region(double x, double y, double z, double radius, double vertical) {
        return new PositionRegion(new PositionTarget(new PositionAnchor(x, y, z, 0, 0), radius, vertical));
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
