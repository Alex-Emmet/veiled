package net.methanium.veiled.infrastructure.navigation.compilation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Connection;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Terminal;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDestinationBinding;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ShardedPathCompilerTest {
    private static final Runnable CHECKPOINT = () -> {};
    private static final int CONTINUATION = ShardedNavigationPage.ADJACENCY_PER_PAGE;
    private static final Vec3 START = new Vec3(6.25, 5, 6.25);
    private static final Vec3 END = new Vec3(7.25, 5, 6.25);
    private static final NavigationPageId COORDINATE = NavigationPageId.containing(START);
    private static final NavigationNodeRef START_REF = new NavigationNodeRef(COORDINATE, 0, CONTINUATION);
    private static final NavigationNodeRef END_REF = new NavigationNodeRef(COORDINATE, 1, 0);

    @Test
    void routesLinkAndExplicitApproachThroughContinuedPhysicalAdjacency(@TempDir Path scratch) throws Exception {
        var stage = scratch.resolve("sharded.bin");
        var pages = physicalPages();
        var identity = ShardedNavigationFile.write(stage, pages, CHECKPOINT);
        var recording = new RecordingOutput();
        var map = definition();
        try (var source = ShardedNavigationFile.open(stage, identity, CHECKPOINT)) {
            source.validatePageStructure(CHECKPOINT);
            var issues = PathNetworkCompiler.compileTo(map, source, scratch, CHECKPOINT, recording);
            assertTrue(issues.stream().noneMatch(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR));
        }

        var direct = new PhysicalArcRef(START_REF, CONTINUATION);
        assertEquals(List.of(START_REF, END_REF), recording.bindings);
        assertEquals(List.of(direct), recording.connection);
        assertEquals(List.of(direct), recording.terminal);
        checkAdmittedContinuation(map, stage, identity, recording);
    }

    private static void checkAdmittedContinuation(MapDefinition map, Path stage, String identity, RecordingOutput expected)
            throws Exception {
        var scratch = stage.getParent();
        try (var database = H2SourceDatabase.create(Files.createDirectory(scratch.resolve("source")), 1)) {
            var repository = database.repository();
            var head = repository.createMap(new UUID(1, 1));
            var destination = LegacySourceReader.destinations(map).getFirst();
            var start = map.paths().points().getFirst();
            var edit = new PathSourceRepository.Edit(head, new UUID(1, 2), new UUID(1, 3), List.of(
                new PathSourceRepository.Put(new PathSourceRepository.Point(start)),
                new PathSourceRepository.Put(new PathSourceRepository.Point(map.paths().points().getLast())),
                new PathSourceRepository.Put(new PathSourceRepository.Link(map.paths().links().getFirst())),
                new PathSourceRepository.Put(destination),
                new PathSourceRepository.Put(new PathSourceRepository.Policy(destination.id(), PathSourceRepository.Configuration.EXPLICIT)),
                new PathSourceRepository.Put(new PathSourceRepository.Approach(new UUID(1, 4), destination.id(), start.id()))));
            var confirmed = (PathSourceRepository.Confirmed) repository.edit(edit, 16);
            var revision = confirmed.outcome().committed().orElseThrow();
            for (boolean cancel : List.of(true, false)) {
                var cancelled = new AtomicBoolean();
                var io = new ArrayDeque<Runnable>();
                var cpu = new ArrayDeque<Runnable>();
                try (var source = repository.pin(revision)) {
                    var compilation = PathNetworkCompiler.compileWitnesses(map, source, stage, identity, false,
                        cpu::addLast, io::addLast, () -> {
                            if (cancelled.get()) throw new CancellationException();
                        });
                    while (cpu.isEmpty()) io.removeFirst().run();

                    cpu.removeFirst().run();
                    io.removeFirst().run();
                    assertTrue(cpu.isEmpty());
                    assertEquals(1, io.size());
                    assertFalse(compilation.isDone());
                    cancelled.set(cancel);
                    io.removeFirst().run();
                    if (cancel) {
                        assertFalse(compilation.isDone());
                        io.removeFirst().run();
                        var failure = assertThrows(CompletionException.class, compilation::join);
                        assertTrue(failure.getCause() instanceof CancellationException);
                        try (var staged = Files.list(scratch)) {
                            assertFalse(staged.anyMatch(file -> file.getFileName().toString().startsWith("road-witnesses-")));
                        }
                        continue;
                    }

                    assertEquals(1, cpu.size());
                    while (!compilation.isDone()) {
                        assertEquals(1, cpu.size() + io.size());
                        (cpu.isEmpty() ? io : cpu).removeFirst().run();
                    }
                    var actual = new RecordingOutput();
                    try (var witnesses = compilation.join(); var physical = ShardedNavigationFile.open(stage, identity, CHECKPOINT)) {
                        witnesses.replay(physical, actual, CHECKPOINT);
                    }
                    assertEquals(expected.bindings, actual.bindings);
                    assertEquals(expected.connection, actual.connection);
                    assertEquals(expected.terminal, actual.terminal);
                }
            }
        }
    }

    private static MapDefinition definition() {
        var from = new PathPoint(new UUID(0, 1), START.x, START.y, START.z);
        var to = new PathPoint(new UUID(0, 2), END.x, END.y, END.z);
        var link = new PathLink(new UUID(0, 3), from.id(), to.id(), PathLink.Direction.FORWARD);
        var destination = new PositionRegion(END.x, END.y, END.z, 0, 0, .1);
        var approved = new PathDestinationBinding(DestinationKey.of(destination), List.of(from.id()));
        var paths = new PathNetworkDefinition(List.of(from, to), List.of(link), List.of(approved));
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "sharded", "Sharded", "sharded",
            new CircularPlayArea(6, 6, 5), new VerticalPlayBounds(0, 12), destination, List.of(), List.of(),
            GameConfigs.standard(), 1, null, null, 1, MapKind.MATCH, SpatialMetadata.EMPTY, null, paths);
    }

    private static List<ShardedNavigationPage> physicalPages() {
        var intermediates = IntStream.range(0, CONTINUATION).mapToObj(index -> new NavigationNodeRef(COORDINATE, 0, index)).toList();
        var firstNodes = new ArrayList<ShardedNavigationPage.Node>();
        for (var ref : intermediates) firstNodes.add(node(ref, 1, 1));
        firstNodes.add(node(START_REF, CONTINUATION + 1L, 0));

        var pages = new ArrayList<ShardedNavigationPage>();
        pages.add(new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(COORDINATE, 0), firstNodes));
        for (var ref : intermediates) {
            pages.add(outgoing(ref, 0, List.of(arc(ref, END_REF))));
            pages.add(incoming(ref, 0, List.of(START_REF)));
        }
        pages.add(outgoing(START_REF, 0, intermediates.stream().map(ref -> arc(START_REF, ref)).toList()));
        pages.add(outgoing(START_REF, CONTINUATION, List.of(arc(START_REF, END_REF))));
        pages.add(new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(COORDINATE, 1),
            List.of(node(END_REF, 0, CONTINUATION + 1L))));
        pages.add(incoming(END_REF, 0, intermediates));
        pages.add(incoming(END_REF, CONTINUATION, List.of(START_REF)));
        return pages;
    }

    private static ShardedNavigationPage.Outgoing outgoing(NavigationNodeRef from, long ordinal, List<NavigationPage.Arc> arcs) {
        var key = ShardedNavigationPage.Key.adjacency(from, ShardedNavigationPage.Kind.OUTGOING, ordinal);
        return new ShardedNavigationPage.Outgoing(key, arcs);
    }

    private static ShardedNavigationPage.Incoming incoming(NavigationNodeRef to, long ordinal, List<NavigationNodeRef> refs) {
        var key = ShardedNavigationPage.Key.adjacency(to, ShardedNavigationPage.Kind.INCOMING, ordinal);
        return new ShardedNavigationPage.Incoming(key, refs);
    }

    private static ShardedNavigationPage.Node node(NavigationNodeRef ref, long outgoing, long incoming) {
        return new ShardedNavigationPage.Node(new NavigationNode(ref.localId(), position(ref)), outgoing, incoming);
    }

    private static NavigationPage.Arc arc(NavigationNodeRef from, NavigationNodeRef target) {
        var to = position(target);
        return new NavigationPage.Arc(target, TraversalType.WALK, position(from).distanceTo(to), List.of(to), List.of());
    }

    private static Vec3 position(NavigationNodeRef ref) {
        if (ref.equals(START_REF)) return START;
        if (ref.equals(END_REF)) return END;
        return new Vec3(5 + ref.localId() * .005, 5, 7.5);
    }

    private static final class RecordingOutput implements PathNetworkCompiler.Output {
        final List<PhysicalArcRef> connection = new ArrayList<>();
        final List<PhysicalArcRef> terminal = new ArrayList<>();
        final List<NavigationNodeRef> bindings = new ArrayList<>();

        @Override public void points(List<Point> points) {
            for (var point : points) bindings.add(point.binding());
        }

        @Override public void connection(Connection connection) { throw new AssertionError("Expected witnessed connection"); }
        @Override public void terminal(Terminal terminal) { throw new AssertionError("Expected witnessed terminal"); }

        @Override public void routedConnection(UUID link, Point from, Point to, PathNetworkCompiler.RouteSteps steps)
                throws IOException {
            assertEquals(END_REF, to.binding());
            collect(steps, connection);
        }

        @Override public void routedTerminal(Point point, DestinationKey destination, PositionRegion target,
                PathNetworkCompiler.RouteSteps steps) throws IOException {
            assertEquals(START_REF, point.binding());
            collect(steps, terminal);
        }

        private static void collect(PathNetworkCompiler.RouteSteps steps, List<PhysicalArcRef> recorded) throws IOException {
            steps.writeTo((witness, piece) -> {
                assertEquals(START, piece.from());
                assertEquals(END, piece.to());
                recorded.add(witness);
            });
        }
    }
}
