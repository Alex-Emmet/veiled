package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.persistence.h2.H2PathSourceRepository;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.map.fixtures.MapFixtures;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.persistence.PathSourceRepository.Change;
import net.methanium.veiled.map.persistence.PathSourceRepository.Put;
import net.minecraft.world.phys.Vec3;

final class SealedRoadChain implements PathGraphAccess, NavigationGraphAccess.Sharded, AutoCloseable {
    private static final Runnable CHECKPOINT = () -> {};
    private static final NavigationPageId PAGE = NavigationPageId.containing(position(0));
    private static final int SHARD_SIZE = ShardedNavigationPage.NODES_PER_SHARD;
    private static final int EDIT_SIZE = 128;
    private static final UUID DESTINATION = new UUID(2, 1);
    private static final UUID SPAWN = new UUID(2, 3);

    private final PagedNavigationFile file;
    private final byte[] header;
    private final NavigationAccounting physical = new NavigationAccounting();
    private int leases;
    private RoadAssetKey delayed;

    SealedRoadChain(Path scratch, int edges, PositionRegion target) throws IOException, SQLException {
        var path = scratch.resolve("chain.bin");
        var authoredTarget = new PositionRegion(target.target(), DESTINATION);
        var first = position(0);
        var spawn = new PositionRegion(new PositionRegion(first.x, first.y, first.z, 0, 0, .001).target(), SPAWN);
        try (var database = H2SourceDatabase.create(Files.createDirectory(scratch.resolve("source")), 1)) {
            var repository = database.repository();
            var head = writeSource(repository, edges, spawn, authoredTarget);
            try (var source = repository.pin(head)) {
                var identity = PinnedNavigationIdentity.capture(source, MapFixtures.map("chain", 1),
                    PagedNavigationFile.STABLE_DESTINATION_FORMAT, CHECKPOINT);
                var physical = ShardedNavigationFile.write(path, sink -> writePhysical(sink, edges), CHECKPOINT);
                PagedNavigationFile.sealShardedPaths(path, physical, 1, identity.pathDigest(), identity.compilationFingerprint(),
                    PagedNavigationFile.STABLE_DESTINATION_FORMAT, writer -> {
                        var from = point(0);
                        writer.points(List.of(from));
                        for (int i = 0; i < edges; i++) {
                            var to = point(i + 1);
                            var previous = from;
                            var arc = arc(i, i + 1);
                            var piece = new CompiledPathPiece(previous.position(), arc.traversal(), arc.cost(), arc.passage(), arc.portals());
                            writer.points(List.of(to));
                            writer.routedConnection(link(i).id(), previous, to, out ->
                                out.accept(new PhysicalArcRef(previous.binding(), 0), piece));
                            from = to;
                        }
                        writer.routedTerminal(from, DestinationKey.authored(authoredTarget), authoredTarget, ignored -> {});
                        writer.routedTerminal(point(0), DestinationKey.authored(spawn), spawn, ignored -> {});
                        return List.of();
                    }, CHECKPOINT);
                try (var verified = PagedNavigationFile.open(path, CHECKPOINT)) {
                    verified.validate(source, scratch, CHECKPOINT);
                    verified.validatePaths(source, identity.pathDigest(), identity.compilationFingerprint(), scratch, CHECKPOINT);
                }
            }
        }
        file = PagedNavigationFile.open(path, CHECKPOINT);
        header = file.header();
    }

    static Vec3 position(int point) { return new Vec3(.5 + point % 2, 1, .5 + point / 2048.0); }

    static DestinationKey destination(PositionRegion target) {
        return DestinationKey.authored(new PositionRegion(target.target(), DESTINATION));
    }

    private static PathSourceRepository.Revision writeSource(H2PathSourceRepository repository, int edges,
            PositionRegion spawn, PositionRegion target) {
        var head = repository.createMap(new UUID(2, 0));
        for (int first = 0; first <= edges; first += EDIT_SIZE / 2) {
            var changes = new ArrayList<Change>();
            for (int i = first; i <= edges && i < first + EDIT_SIZE / 2; i++) {
                var position = position(i);
                changes.add(new Put(new PathSourceRepository.Point(new PathPoint(pointId(i), position.x, position.y, position.z))));
                if (i > 0) changes.add(new Put(new PathSourceRepository.Link(link(i - 1))));
            }
            head = edit(repository, head, changes);
        }
        return edit(repository, head, List.of(
            new Put(new PathSourceRepository.Destination(SPAWN, PathSourceRepository.DestinationKind.SPAWN, spawn)),
            new Put(new PathSourceRepository.Destination(DESTINATION, PathSourceRepository.DestinationKind.EXECUTION, target))));
    }

    private static PathSourceRepository.Revision edit(H2PathSourceRepository repository,
            PathSourceRepository.Revision head, List<Change> changes) {
        var edit = new PathSourceRepository.Edit(head, UUID.randomUUID(), new UUID(2, 2), changes);
        var result = assertInstanceOf(PathSourceRepository.Confirmed.class, repository.edit(edit, EDIT_SIZE));
        assertTrue(result.cleanupFailure().isEmpty());
        return result.outcome().committed().orElseThrow();
    }

    void delay(RoadAssetKey key) { delayed = key; }

    int activeLeases() { return leases + Math.toIntExact(physical.usage().graphUnits()); }

    @Override public NavigationArtifactIdentity identity() { return file.identity(); }
    @Override public boolean hasCatalogue() { return true; }
    @Override public boolean pagedRoads() { return true; }
    @Override public Asset<PathCatalogue> catalogue() { throw new AssertionError("Unexpected legacy catalogue"); }
    @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) { throw new AssertionError("Unexpected legacy chunk"); }

    @Override public Asset<RoadIndex.Page> page(RoadAssetKey key) {
        if (key.equals(delayed)) return new Asset.Missing<>();
        try {
            var page = PagedNavigationFile.receiveRoad(header, key, file.transferPath(key, CHECKPOINT), CHECKPOINT);
            leases++;
            return new Asset.Available<>(page, () -> leases--);
        } catch (IOException failure) {
            return new Asset.Failed<>(failure);
        }
    }

    @Override public NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
        try {
            return PagedNavigationFile.receive(header, key, file.transfer(key, CHECKPOINT), CHECKPOINT).lookup(physical);
        } catch (IOException failure) {
            return new NavigationPageLookup.Failed(key.coordinate(), failure);
        }
    }

    private static void writePhysical(ShardedNavigationFile.PageSink sink, int edges) throws IOException {
        for (int start = 0; start <= edges; start += SHARD_SIZE) {
            int limit = Math.min(start + SHARD_SIZE, edges + 1);
            var nodes = IntStream.range(start, limit).mapToObj(i -> {
                int degree = i == 0 || i == edges ? 1 : 2;
                return new ShardedNavigationPage.Node(new NavigationNode(i % SHARD_SIZE, position(i)), degree, degree);
            }).toList();
            sink.append(new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(PAGE, start / SHARD_SIZE), nodes));
            for (int i = start; i < limit; i++) {
                var outgoing = new ArrayList<NavigationPage.Arc>(2);
                var incoming = new ArrayList<NavigationNodeRef>(2);
                if (i < edges) {
                    outgoing.add(arc(i, i + 1));
                    incoming.add(ref(i + 1));
                }
                if (i > 0) {
                    outgoing.add(arc(i, i - 1));
                    incoming.addFirst(ref(i - 1));
                }

                var owner = ref(i);
                var out = ShardedNavigationPage.Key.adjacency(owner, ShardedNavigationPage.Kind.OUTGOING, 0);
                var in = ShardedNavigationPage.Key.adjacency(owner, ShardedNavigationPage.Kind.INCOMING, 0);
                sink.append(new ShardedNavigationPage.Outgoing(out, outgoing));
                sink.append(new ShardedNavigationPage.Incoming(in, incoming));
            }
        }
    }

    private static NavigationPage.Arc arc(int from, int to) {
        var next = position(to);
        return new NavigationPage.Arc(ref(to), TraversalType.WALK, position(from).distanceTo(next), List.of(next), List.of());
    }

    private static CompiledPathNetwork.Point point(int index) {
        return new CompiledPathNetwork.Point(pointId(index), position(index), ref(index));
    }

    private static UUID pointId(int index) { return new UUID(0, index); }

    private static PathLink link(int index) {
        return new PathLink(new UUID(1, index), pointId(index), pointId(index + 1), PathLink.Direction.FORWARD);
    }

    private static NavigationNodeRef ref(int index) { return new NavigationNodeRef(PAGE, index / SHARD_SIZE, index % SHARD_SIZE); }

    @Override public void close() throws IOException { file.close(); }
}
