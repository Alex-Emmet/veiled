package net.methanium.veiled.infrastructure.navigation.compilation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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
    void routesLinkAndExplicitApproachThroughContinuedPhysicalAdjacency(@TempDir Path scratch) throws IOException {
        var stage = scratch.resolve("sharded.bin");
        var pages = physicalPages();
        var identity = ShardedNavigationFile.write(stage, pages, CHECKPOINT);
        var recording = new RecordingOutput();
        try (var source = ShardedNavigationFile.open(stage, identity, CHECKPOINT)) {
            source.validatePageStructure(CHECKPOINT);
            var issues = PathNetworkCompiler.compileTo(definition(), source, scratch, CHECKPOINT, recording);
            assertTrue(issues.stream().noneMatch(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR));
        }

        var direct = new PhysicalArcRef(START_REF, CONTINUATION);
        assertEquals(List.of(START_REF, END_REF), recording.bindings);
        assertEquals(List.of(direct), recording.connection);
        assertEquals(List.of(direct), recording.terminal);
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
        List<NavigationNodeRef> bindings;

        @Override public void points(List<Point> points) {
            bindings = points.stream().map(Point::binding).toList();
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
