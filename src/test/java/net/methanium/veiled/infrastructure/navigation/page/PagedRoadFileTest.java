package net.methanium.veiled.infrastructure.navigation.page;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKeyCodec;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PagedRoadFileTest {
    private static final Runnable CHECKPOINT = () -> {};
    private static final NavigationPageId COORDINATE = NavigationPageId.at(0, 0, 0);
    private static final int EDGES = RoadIndex.PORTALS_PER_PAGE + 1;
    private static final double STEP_WIDTH = 3;

    @Test void persistsContinuingDependenciesAndAuthenticatesSpatialAbsence(@TempDir Path scratch) throws IOException {
        var from = point(0);
        var to = point(EDGES);
        var link = new PathLink(new UUID(0, 4), from.id(), to.id(), PathLink.Direction.FORWARD);
        var paths = new PathNetworkDefinition(List.of(source(from), source(to)), List.of(link));
        var input = new NavigationValidationInput(List.of(), paths);
        try (var sealed = seal(scratch, input, out -> {
            out.points(List.of(from, to));
            out.routedConnection(link.id(), from, to, route -> {
                for (int edge = 0; edge < EDGES; edge++) {
                    route.accept(new PhysicalArcRef(ref(edge), 0), piece(edge));
                }
            });
            return List.of();
        })) {
            sealed.validate(input.destinations(), scratch, CHECKPOINT);
            sealed.validatePaths(input, scratch, CHECKPOINT);
            var outgoing = assertInstanceOf(RoadIndex.Outgoing.class, receive(sealed, new RoadAssetKey.Outgoing(from.id(), 0)));
            var descriptor = outgoing.routes().getFirst();
            assertEquals(EDGES, descriptor.dependencies());
            var first = assertInstanceOf(RoadIndex.Dependencies.class, receive(sealed, new RoadAssetKey.Dependencies(descriptor.id(), 0)));
            assertTrue(first.more());
            assertEquals(RoadIndex.PORTALS_PER_PAGE, first.positions().size());
            var finalKey = new RoadAssetKey.Dependencies(descriptor.id(), 1);
            var last = assertInstanceOf(RoadIndex.Dependencies.class, receive(sealed, finalKey));
            assertFalse(last.more());
            assertEquals(List.of(portal(EDGES - 1)), last.positions());

            var firstInteriors = assertInstanceOf(RoadIndex.Interior.class,
                receive(sealed, new RoadAssetKey.Interior(COORDINATE, 0)));
            var lastInteriors = assertInstanceOf(RoadIndex.Interior.class,
                receive(sealed, new RoadAssetKey.Interior(COORDINATE, 1)));
            assertTrue(firstInteriors.more());
            assertFalse(lastInteriors.more());
            assertEquals(RoadIndex.RECORDS_PER_PAGE, firstInteriors.entries().size());
            assertEquals(new RoadIndex.Entry(ref(1), position(1), from.id(), 0, 0, 1),
                firstInteriors.entries().getFirst());
            assertEquals(new RoadIndex.Entry(ref(EDGES - 1), position(EDGES - 1), from.id(), 0, 0, EDGES - 1),
                lastInteriors.entries().getLast());

            byte[] damaged = sealed.transferPath(finalKey, CHECKPOINT);
            damaged[damaged.length - 1] ^= 1;
            assertThrows(InvalidNavigationArtifactException.class,
                () -> PagedNavigationFile.receiveRoad(sealed.header(), finalKey, damaged, CHECKPOINT));
            var below = new NavigationPageId(COORDINATE.value() - 1);
            var absent = assertInstanceOf(RoadIndex.Absent.class, receive(sealed, new RoadAssetKey.Spatial(below, 0)));
            assertEquals(COORDINATE, absent.spatialSuccessor());

            byte[] invalidRoot = sealed.header();
            ByteBuffer.wrap(invalidRoot).putLong(invalidRoot.length - RoadAssetDirectory.ROOT_BYTES, Long.MIN_VALUE);
            assertThrows(InvalidNavigationArtifactException.class, () -> PagedNavigationFile.hasPaths(invalidRoot));
        }
    }

    @Test void rejectsAnAuthenticatedApproachAboveTheCompilationCost(@TempDir Path scratch) throws IOException {
        var from = point(0);
        int goal = (int) (NavigationValidationInput.MAX_FINAL_APPROACH_COST / STEP_WIDTH) + 1;
        var end = position(goal);
        var target = new PositionRegion(end.x, end.y, end.z, 0, 0, .001);
        var destination = DestinationKey.of(target);
        var paths = new PathNetworkDefinition(List.of(source(from)), List.of()).setBinding(destination, List.of(from.id()));
        var input = new NavigationValidationInput(List.of(target), paths);
        try (var sealed = seal(scratch, input, out -> {
            out.points(List.of(from));
            out.routedTerminal(from, destination, target, route -> {
                for (int edge = 0; edge < goal; edge++) route.accept(new PhysicalArcRef(ref(edge), 0), piece(edge));
            });
            return List.of();
        })) {
            assertThrows(InvalidNavigationArtifactException.class, () -> sealed.validatePaths(input, scratch, CHECKPOINT));
        }
    }

    private static PagedNavigationFile seal(Path scratch, NavigationValidationInput input, PagedNavigationFile.PathProducer producer)
            throws IOException {
        var file = scratch.resolve("navigation.bin");
        var identity = ShardedNavigationFile.write(file, PagedRoadFileTest::writePhysical, CHECKPOINT);
        PagedNavigationFile.sealShardedPaths(file, identity, 1, input, producer, CHECKPOINT);
        return PagedNavigationFile.open(file, CHECKPOINT);
    }

    @Test void wideRoadIndexesSurviveTheTypedKeyCodec() {
        var key = new RoadAssetKey.Geometry(Long.MAX_VALUE, (long) Integer.MAX_VALUE + 1);
        assertEquals(key, RoadAssetKeyCodec.decode(RoadAssetKeyCodec.encode(key)));
    }

    @Test void anExactOriginRangeSpansOnlyItsMatchingInteriorPages(@TempDir Path scratch) throws IOException {
        var first = position(0);
        var middle = position(2);
        var last = position(4);
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        try (var entries = new RoadEntryPages(scratch, true, CHECKPOINT)) {
            for (int i = RoadIndex.RECORDS_PER_PAGE; i > 0; i--) {
                entries.add(new RoadIndex.Entry(ref(i), middle, new UUID(0, i), 0, 0, 1));
            }
            entries.add(new RoadIndex.Entry(ref(1), last, new UUID(0, 0), 0, 0, 1));
            entries.add(new RoadIndex.Entry(ref(3), first, new UUID(0, 0), 0, 0, 1));
            entries.visit(pages::put);
        }
        var key = new RoadAssetKey.InteriorOrigin(middle);
        assertEquals(key, RoadAssetKeyCodec.decode(RoadAssetKeyCodec.encode(key)));
        var range = new RoadIndex.InteriorRange(0, 1);
        assertEquals(range, pages.get(key));
        assertEquals(new RoadIndex.InteriorRange(0, 0), pages.get(new RoadAssetKey.InteriorOrigin(first)));
        assertEquals(new RoadIndex.InteriorRange(1, 1), pages.get(new RoadAssetKey.InteriorOrigin(last)));
        assertEquals(range, RoadPageCodec.decode(key, RoadPageCodec.encode(range), PagedNavigationFile.ALL_APPROACHES_FORMAT, CHECKPOINT));
        assertThrows(InvalidNavigationArtifactException.class, () -> RoadPageCodec.decode(
            key, RoadPageCodec.encode(range), PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT, CHECKPOINT));
    }

    private static RoadIndex.Page receive(PagedNavigationFile file, RoadAssetKey key) throws IOException {
        return PagedNavigationFile.receiveRoad(file.header(), key, file.transferPath(key, CHECKPOINT), CHECKPOINT);
    }

    private static void writePhysical(ShardedNavigationFile.PageSink sink) throws IOException {
        var nodes = IntStream.rangeClosed(0, EDGES).mapToObj(index -> new ShardedNavigationPage.Node(
            new NavigationNode(index, position(index)), index == EDGES ? 0 : 1, index == 0 ? 0 : 1)).toList();
        sink.append(new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(COORDINATE, 0), nodes));
        for (int index = 0; index <= EDGES; index++) {
            var node = ref(index);
            if (index < EDGES) sink.append(new ShardedNavigationPage.Outgoing(
                ShardedNavigationPage.Key.adjacency(node, ShardedNavigationPage.Kind.OUTGOING, 0), List.of(arc(index))));
            if (index > 0) sink.append(new ShardedNavigationPage.Incoming(
                ShardedNavigationPage.Key.adjacency(node, ShardedNavigationPage.Kind.INCOMING, 0), List.of(ref(index - 1))));
        }
    }

    private static NavigationPage.Arc arc(int index) {
        var next = position(index + 1);
        return new NavigationPage.Arc(ref(index + 1), TraversalType.WALK, position(index).distanceTo(next), List.of(next), List.of(portal(index)));
    }

    private static CompiledPathPiece piece(int index) {
        var arc = arc(index);
        return new CompiledPathPiece(position(index), arc.traversal(), arc.cost(), arc.passage(), arc.portals());
    }

    private static CompiledPathNetwork.Point point(int index) {
        return new CompiledPathNetwork.Point(new UUID(0, index), position(index), ref(index));
    }

    private static PathPoint source(CompiledPathNetwork.Point compiled) {
        var point = compiled.position();
        return new PathPoint(compiled.id(), point.x, point.y, point.z);
    }

    private static NavigationNodeRef ref(int index) { return new NavigationNodeRef(COORDINATE, 0, index); }
    private static Vec3 position(int index) { return new Vec3(.25 + index % 2 * STEP_WIDTH, 1, .5 + index * .01); }
    private static BlockPos portal(int index) { return new BlockPos(index, 1, 0); }
}
