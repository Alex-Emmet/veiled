package net.methanium.veiled.infrastructure.navigation.page;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.BitSet;
import java.util.Iterator;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchResult;
import net.methanium.veiled.infrastructure.navigation.search.PagedNavigationPlanner;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ShardedNavigationFileTest {
    private static final Runnable CHECKPOINT = () -> {};
    private static final NavigationPageId COORDINATE = NavigationPageId.at(0, 0, 0);
    private static final NavigationNodeRef ORIGIN = new NavigationNodeRef(COORDINATE, 0, 0);
    private static final int DENSE_SHARD = NavigationPage.MAX_NODES / ShardedNavigationPage.NODES_PER_SHARD;
    private static final int DEGREE = NavigationPage.MAX_OUTGOING_PER_NODE + 1;

    @Test
    void resolvesNodesAndBothAdjacencyDirectionsAcrossHistoricalCoordinateAndDegreeLimits(@TempDir Path root)
            throws IOException {
        var stage = root.resolve("physical.bin");
        var identity = ShardedNavigationFile.write(stage, ShardedNavigationFileTest::densePages, CHECKPOINT);
        try (var source = ShardedNavigationFile.open(stage, identity, CHECKPOINT)) {
            source.validatePageStructure(CHECKPOINT);
            var last = target(DEGREE - 1);
            assertTrue(last.shard() * ShardedNavigationPage.NODES_PER_SHARD + last.localId() > NavigationPage.MAX_NODES);
            assertEquals(DEGREE, source.node(ORIGIN, CHECKPOINT).outgoing());
            assertEquals(position(last), source.node(last, CHECKPOINT).geometry().position());
            var witnessed = source.arc(new PhysicalArcRef(ORIGIN, DEGREE - 1), CHECKPOINT);
            assertEquals(ORIGIN.localId(), witnessed.source().id());
            assertEquals(last, witnessed.geometry().target());

            var incomingKey = ShardedNavigationPage.Key.adjacency(ORIGIN, ShardedNavigationPage.Kind.INCOMING, DEGREE - 1);
            var incoming = assertInstanceOf(ShardedNavigationPage.Incoming.class, source.read(incomingKey, CHECKPOINT));
            assertEquals(List.of(last), incoming.entries());
            assertThrows(InvalidNavigationArtifactException.class, () -> source.arc(new PhysicalArcRef(ORIGIN, DEGREE), CHECKPOINT));
        }
    }

    @Test
    void rejectsMissingContinuationsAndCorruptedPayloads(@TempDir Path root) throws IOException {
        var incomplete = root.resolve("incomplete.bin");
        var shard = new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(COORDINATE, 0),
            List.of(node(ORIGIN, 1, 0)));
        var identity = ShardedNavigationFile.write(incomplete, List.of(shard), CHECKPOINT);
        try (var source = ShardedNavigationFile.open(incomplete, identity, CHECKPOINT)) {
            assertThrows(InvalidNavigationArtifactException.class, () -> source.validatePageStructure(CHECKPOINT));
            assertThrows(InvalidNavigationArtifactException.class, () -> source.arc(new PhysicalArcRef(ORIGIN, 0), CHECKPOINT));
        }

        try (var file = FileChannel.open(incomplete, StandardOpenOption.WRITE)) {
            file.position(ShardedNavigationFile.HEADER_BYTES);
            PagedNavigationFile.writeFully(file, ByteBuffer.wrap(new byte[] {(byte) 0xff}));
        }
        try (var source = ShardedNavigationFile.open(incomplete, identity, CHECKPOINT)) {
            assertThrows(InvalidNavigationArtifactException.class, () -> source.node(ORIGIN, CHECKPOINT));
        }
    }

    @Test void authenticatesSeedCellsAndRejectsAnOmittedOrChangedSupport(@TempDir Path root) throws IOException {
        var lower = new NavigationNode(0, new Vec3(-.25, .75, .5), NavigationNodeKind.GROUND);
        var upper = new NavigationNode(1, new Vec3(-.25, 2.25, .5), NavigationNodeKind.GROUND);
        var ladder = new NavigationNode(2, new Vec3(-.25, 2.25, .5), NavigationNodeKind.LADDER);
        var coordinate = NavigationPageId.containing(lower.position());
        var nodes = new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(coordinate, 0),
            List.of(lower, upper, ladder).stream().map(node -> new ShardedNavigationPage.Node(node, 0, 0)).toList());
        var lowerPage = seedPage(coordinate, lower, lower.position());
        var upperPage = seedPage(coordinate, upper, upper.position());
        var ladderPage = seedPage(coordinate, ladder, ladder.position());
        var stage = root.resolve("seed-index.bin");
        var identity = ShardedNavigationFile.write(stage, List.of(nodes, lowerPage, upperPage, ladderPage), CHECKPOINT);
        try (var source = ShardedNavigationFile.open(stage, identity, CHECKPOINT)) {
            source.validatePageStructure(true, CHECKPOINT);
            assertThrows(InvalidNavigationArtifactException.class, () -> source.validatePageStructure(CHECKPOINT));
            var origin = new Vec3(-.02, 2.25, .5);
            var standing = NavigationSeedValidator.candidateSeedPages(origin, false);
            var climbing = NavigationSeedValidator.candidateSeedPages(origin, true);
            assertTrue(standing.contains(upperPage.key()));
            assertTrue(climbing.contains(ladderPage.key()));
            var empty = standing.stream().filter(key -> !key.coordinate().equals(coordinate)).findFirst().orElseThrow();
            assertNull(source.receive(empty, source.transfer(empty, CHECKPOINT), CHECKPOINT).page());
            var encoded = source.transfer(ladderPage.key(), CHECKPOINT);
            assertEquals(ladderPage, source.receive(ladderPage.key(), encoded, CHECKPOINT).page());
        }

        var incomplete = root.resolve("missing-seed.bin");
        var wrong = root.resolve("wrong-seed.bin");
        var omitted = ShardedNavigationFile.write(incomplete, List.of(nodes, lowerPage, upperPage), CHECKPOINT);
        var wrongLadder = seedPage(coordinate, ladder, ladder.position().add(0, .125, 0));
        var changed = ShardedNavigationFile.write(wrong, List.of(nodes, lowerPage, upperPage, wrongLadder), CHECKPOINT);
        try (var missing = ShardedNavigationFile.open(incomplete, omitted, CHECKPOINT);
                var invalid = ShardedNavigationFile.open(wrong, changed, CHECKPOINT)) {
            assertThrows(InvalidNavigationArtifactException.class, () -> missing.validatePageStructure(true, CHECKPOINT));
            assertThrows(InvalidNavigationArtifactException.class, () -> invalid.validatePageStructure(true, CHECKPOINT));
        }
    }

    private static ShardedNavigationPage.Seeds seedPage(NavigationPageId coordinate, NavigationNode node, Vec3 position) {
        var key = ShardedNavigationPage.Key.seeds(coordinate, ShardedNavigationPage.seedBucket(node), 0);
        return new ShardedNavigationPage.Seeds(key, List.of(new ShardedNavigationPage.Seed(new NavigationNodeRef(coordinate, node.id()), position)));
    }

    @Test void individualProofIsReadableAfterAnotherPageBreaksTheBatch(@TempDir Path root) throws IOException {
        var stage = root.resolve("batch.bin");
        var neighbor = new NavigationNodeRef(COORDINATE, 1, 0);
        var healthy = new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(COORDINATE, 0), List.of(node(ORIGIN, 0, 0)));
        var damaged = new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(COORDINATE, 1), List.of(node(neighbor, 0, 0)));
        var identity = ShardedNavigationFile.write(stage, List.of(healthy, damaged), CHECKPOINT);
        try (var source = ShardedNavigationFile.open(stage, identity, CHECKPOINT);
                var output = FileChannel.open(stage, StandardOpenOption.WRITE)) {
            long offset = source.pageStorageOffset(damaged.key(), CHECKPOINT);
            output.write(ByteBuffer.wrap(new byte[] {(byte) 0xff}), offset);
            assertThrows(InvalidNavigationArtifactException.class, () -> source.transferRequested(
                List.of(healthy.key(), damaged.key()), PagedNavigationFile.MAX_SHARDED_TRANSFER_BYTES, CHECKPOINT));
            var proof = source.transfer(healthy.key(), CHECKPOINT);
            assertEquals(healthy, source.receive(healthy.key(), proof, CHECKPOINT).page());
        }
    }

    @Test
    void sealedArtifactServesAuthenticatedContinuedRoutesToTheRuntimePlanner(@TempDir Path root) throws IOException {
        var stage = root.resolve("navigation.bin");
        var identity = ShardedNavigationFile.write(stage, ShardedNavigationFileTest::densePages, CHECKPOINT);
        var source = position(ORIGIN);
        var target = position(target(DEGREE - 1));
        var destination = region(target);
        var input = new NavigationValidationInput(List.of(region(source), destination), PathNetworkDefinition.EMPTY);
        PagedNavigationFile.sealShardedPaths(stage, identity, 37, input, ignored -> List.of(), CHECKPOINT);

        try (var sealed = PagedNavigationFile.open(stage, CHECKPOINT); var graph = new RemoteGraph(sealed);
                var planner = new PagedNavigationPlanner(graph, destination, source, false, NavigationObstacles.EMPTY, null, Set.of())) {
            assertEquals(37, PagedNavigationFile.revision(sealed.header()));
            sealed.validate(input.destinations(), root, CHECKPOINT);
            sealed.validatePaths(input, CHECKPOINT);

            var key = ShardedNavigationPage.Key.adjacency(ORIGIN, ShardedNavigationPage.Kind.OUTGOING, DEGREE - 1);
            byte[] transfer = sealed.transfer(key, CHECKPOINT);
            assertInstanceOf(ShardedNavigationPage.Outgoing.class,
                PagedNavigationFile.receive(sealed.header(), key, transfer, CHECKPOINT).page());
            transfer[transfer.length - 1] ^= 1;
            assertThrows(InvalidNavigationArtifactException.class,
                () -> PagedNavigationFile.receive(sealed.header(), key, transfer, CHECKPOINT));

            var first = ShardedNavigationPage.Key.adjacency(ORIGIN, ShardedNavigationPage.Kind.INCOMING, 0);
            var sibling = ShardedNavigationPage.Key.adjacency(ORIGIN, ShardedNavigationPage.Kind.OUTGOING, 0);
            byte[] batch = sealed.transferBatch(first, PagedNavigationFile.MAX_SHARDED_TRANSFER_BYTES, CHECKPOINT);
            assertEquals(List.of(first, sibling), PagedNavigationFile.receiveBatch(sealed.header(), first, batch, CHECKPOINT)
                .stream().map(page -> page.page().key()).toList());
            assertThrows(InvalidNavigationArtifactException.class,
                () -> PagedNavigationFile.receiveBatch(sealed.header(), sibling, batch, CHECKPOINT));
            var requested = List.of(ShardedNavigationPage.Key.nodes(COORDINATE, 0), first, key);
            var explicit = sealed.sharded().transferRequested(requested, PagedNavigationFile.MAX_SHARDED_TRANSFER_BYTES, CHECKPOINT);
            assertEquals(requested, PagedNavigationFile.receiveBatch(sealed.header(), requested, explicit.bytes(), CHECKPOINT)
                .stream().map(page -> page.page().key()).toList());
            assertThrows(InvalidNavigationArtifactException.class,
                () -> PagedNavigationFile.receiveBatch(sealed.header(), List.of(requested.getFirst(), sibling), explicit.bytes(), CHECKPOINT));
            var retry = sealed.sharded().transferRequested(List.of(key), PagedNavigationFile.MAX_SHARDED_TRANSFER_BYTES, CHECKPOINT);
            assertEquals(key, PagedNavigationFile.receiveBatch(sealed.header(), List.of(key), retry.bytes(), CHECKPOINT).getFirst().page().key());
            batch[batch.length - 1] ^= 1;
            assertThrows(InvalidNavigationArtifactException.class,
                () -> PagedNavigationFile.receiveBatch(sealed.header(), first, batch, CHECKPOINT));

            for (int step = 0; step < 512; step++) {
                var result = planner.search(1_024);
                switch (result) {
                    case NavigationSearchResult.AwaitingPages(var pages) -> {
                        for (var page : pages) graph.load(page);
                    }
                    case NavigationSearchResult.Incomplete ignored -> {}
                    case NavigationSearchResult.Found found -> {
                        assertEquals(List.of(source, target), found.route().waypoints());
                        assertTrue(graph.loaded.containsKey(key));
                        return;
                    }
                    default -> throw new AssertionError("Unexpected navigation result " + result);
                }
            }
            throw new AssertionError("Sharded route did not settle");
        }
    }

    @Test
    void historicalCodecsRejectShardReferencesAndNewOrdinalsWithoutTruncation() {
        var arc = new PhysicalArcRef(ORIGIN, (long) Integer.MAX_VALUE + 7);
        long first = ShardedNavigationPage.Key.adjacency(ORIGIN, ShardedNavigationPage.Kind.OUTGOING, arc.outgoingOrdinal())
            .firstOrdinal();
        assertEquals((long) Integer.MAX_VALUE + 1, first);

        var from = position(ORIGIN);
        var to = position(target(0));
        var piece = new CompiledPathPiece(from, TraversalType.WALK, from.distanceTo(to), List.of(to), List.of());
        assertThrows(InvalidNavigationArtifactException.class,
            () -> PathAssetCodec.encodeChunk(List.of(piece), List.of(arc), CHECKPOINT));
        assertThrows(InvalidNavigationArtifactException.class,
            () -> PathAssetCodec.encodeChunk(List.of(piece), List.of(new PhysicalArcRef(target(0), 0)), CHECKPOINT));
    }

    @Test
    void packsNearbyOutgoingPagesInOnePassWithinTheFragmentBudget(@TempDir Path root) throws IOException {
        var stage = root.resolve("branching-physical.bin");
        var refs = IntStream.range(0, 64).mapToObj(index -> new NavigationNodeRef(COORDINATE, 0, index)).toList();
        var nodes = new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(COORDINATE, 0),
            refs.stream().map(ref -> node(ref, 3, 3)).toList());
        var pages = Stream.concat(Stream.of(nodes), refs.stream().flatMap(ref -> {
            int id = ref.localId();
            var successors = Stream.of(1, 4, 16).map(distance -> refs.get((id + distance) % refs.size())).sorted().toList();
            var predecessors = Stream.of(1, 4, 16).map(distance -> refs.get(Math.floorMod(id - distance, refs.size()))).sorted().toList();
            return Stream.of(outgoing(ref, 0, successors.stream().map(next -> arc(ref, next)).toList()),
                incoming(ref, 0, predecessors));
        })).toList();
        var hash = ShardedNavigationFile.write(stage, pages, CHECKPOINT);
        var required = ShardedNavigationPage.Key.adjacency(refs.get(32), ShardedNavigationPage.Kind.OUTGOING, 0);

        try (var source = ShardedNavigationFile.open(stage, hash, CHECKPOINT)) {
            int budget = 16 * 1024;
            var reads = new AtomicInteger();
            var batch = source.transferBatch(required, budget, reads::incrementAndGet);
            var decoded = source.receiveBatch(required, batch, CHECKPOINT);
            assertEquals(required, decoded.getFirst().page().key());
            assertTrue(batch.length <= budget);
            assertTrue(batch.length > budget * 9 / 10);
            assertTrue(decoded.size() > 20);
            assertTrue(decoded.stream().allMatch(page -> page.page() instanceof ShardedNavigationPage.Outgoing));

            var separate = new AtomicInteger();
            for (var page : decoded) source.transfer(page.page().key(), separate::incrementAndGet);
            assertTrue(reads.get() * 3 < separate.get() * 2,
                () -> "Packed proof checkpoints " + reads.get() + " compared with " + separate.get() + " separate checkpoints");

            var requested = List.of(required, ShardedNavigationPage.Key.nodes(COORDINATE, 0),
                ShardedNavigationPage.Key.adjacency(refs.get(0), ShardedNavigationPage.Kind.INCOMING, 0));
            var prefix = source.transferRequested(requested.subList(0, 2), budget, CHECKPOINT);
            var bounded = source.transferRequested(requested, prefix.bytes().length, CHECKPOINT);
            assertEquals(requested.subList(0, 2), bounded.included());
            assertEquals(bounded.included(), source.receiveBatch(required, requested, bounded.bytes(), CHECKPOINT)
                .stream().map(page -> page.page().key()).toList());
            var nearby = decoded.stream().limit(8).map(page -> page.page().key()).toList();
            var nearbyBatch = source.transferRequested(nearby, budget, CHECKPOINT);
            int individualBytes = 0;
            for (var key : nearby) individualBytes += source.transfer(key, CHECKPOINT).length;
            assertEquals(nearby, nearbyBatch.included());
            assertTrue(nearbyBatch.bytes().length < individualBytes);
            var missing = ShardedNavigationPage.Key.nodes(NavigationPageId.at(100, 0, 0), 0);
            var absent = source.transferRequested(List.of(missing, required), budget, CHECKPOINT);
            var missingPage = source.receiveBatch(missing, List.of(missing, required), absent.bytes(), CHECKPOINT).getFirst();
            assertNull(missingPage.page());

            var requiredWithNodes = List.of(required, nodes.key());
            var locality = source.transferRequested(requiredWithNodes, budget, new BitSet(), CHECKPOINT);
            assertEquals(requiredWithNodes, locality.included().subList(0, requiredWithNodes.size()));
            assertTrue(locality.included().size() > requiredWithNodes.size());
            assertEquals(locality.included(), source.receiveBatch(required, requiredWithNodes, locality.bytes(), CHECKPOINT)
                .stream().map(page -> page.page().key()).toList());
            assertThrows(InvalidNavigationArtifactException.class,
                () -> source.receiveBatch(required, List.of(required), locality.bytes(), CHECKPOINT));
            var allOutgoingSent = new BitSet();
            allOutgoingSent.set(0, refs.size());
            var requiredRetry = source.transferRequested(requiredWithNodes, budget, allOutgoingSent, CHECKPOINT);
            assertEquals(requiredWithNodes, requiredRetry.included());

            var sent = new BitSet();
            for (var page : decoded) sent.set(page.page().key().localNode());
            var retry = source.transferBatch(required, budget, sent, CHECKPOINT);
            var retried = source.receiveBatch(required, retry.bytes(), CHECKPOINT);
            assertEquals(required, retried.getFirst().page().key());
            assertEquals(retry.included(), retried.stream().map(page -> page.page().key()).toList());
            assertTrue(retried.stream().skip(1).noneMatch(page -> sent.get(page.page().key().localNode())));
        }
    }

    @Test
    void routedCodecRoundTripsShardedReferencesAndLongOutgoingOrdinals() throws IOException {
        var node = target(0);
        var witness = new PhysicalArcRef(node, (long) Integer.MAX_VALUE + 7);
        var from = position(node);
        var to = position(ORIGIN);
        var piece = new CompiledPathPiece(from, TraversalType.WALK, from.distanceTo(to), List.of(to), List.of());
        var bytes = PathAssetCodec.encodeChunk(List.of(piece), List.of(witness), true, CHECKPOINT);
        var decoded = PathAssetCodec.decodeChunk(bytes, true, true, CHECKPOINT);
        assertEquals(List.of(witness), decoded.witnesses());
        assertEquals(List.of(piece), decoded.pieces());
    }

    private static final class RemoteGraph implements NavigationGraphAccess.Sharded, AutoCloseable {
        private final PagedNavigationFile sealed;
        private final NavigationAccounting accounting = new NavigationAccounting();
        private final HashMap<ShardedNavigationPage.Key, NavigationPageLookup> loaded = new HashMap<>();

        private RemoteGraph(PagedNavigationFile sealed) { this.sealed = sealed; }

        @Override public NavigationArtifactIdentity identity() { return sealed.identity(); }

        @Override public NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
            var page = loaded.get(key);
            if (page instanceof NavigationPageLookup.Available available)
                return new NavigationPageLookup.Available(available.lease().retain());
            return page != null ? page : new NavigationPageLookup.Missing(key.coordinate());
        }

        void load(ShardedNavigationPage.Key key) throws IOException {
            var received = PagedNavigationFile.receive(sealed.header(), key, sealed.transfer(key, CHECKPOINT), CHECKPOINT);
            loaded.put(key, received.lookup(accounting));
        }

        @Override public void close() {
            for (var lookup : loaded.values()) {
                if (lookup instanceof NavigationPageLookup.Available available) available.lease().close();
            }
        }
    }

    private static PositionRegion region(Vec3 point) {
        return new PositionRegion(point.x, point.y, point.z, 0, 0, .0002);
    }

    private static Iterator<ShardedNavigationPage> densePages() {
        return IntStream.rangeClosed(0, DENSE_SHARD).boxed().flatMap(ShardedNavigationFileTest::pagesInShard).iterator();
    }

    private static Stream<ShardedNavigationPage> pagesInShard(int shard) {
        int count = shard == DENSE_SHARD ? DEGREE : ShardedNavigationPage.NODES_PER_SHARD;
        var nodes = IntStream.range(0, count).mapToObj(index -> {
            var ref = new NavigationNodeRef(COORDINATE, shard, index);
            int degree = ref.equals(ORIGIN) ? DEGREE : shard == DENSE_SHARD ? 1 : 0;
            return node(ref, degree, degree);
        }).toList();
        var record = new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(COORDINATE, shard), nodes);
        Stream<ShardedNavigationPage> adjacency;
        if (shard == 0) {
            adjacency = Stream.concat(originAdjacency(ShardedNavigationPage.Kind.OUTGOING),
                originAdjacency(ShardedNavigationPage.Kind.INCOMING));
        } else if (shard == DENSE_SHARD) {
            adjacency = IntStream.range(0, count).mapToObj(ShardedNavigationFileTest::target)
                .flatMap(ref -> Stream.of(outgoing(ref, 0, List.of(arc(ref, ORIGIN))), incoming(ref, 0, List.of(ORIGIN))));
        } else {
            adjacency = Stream.empty();
        }
        return Stream.concat(Stream.of(record), adjacency);
    }

    private static Stream<ShardedNavigationPage> originAdjacency(ShardedNavigationPage.Kind kind) {
        return IntStream.iterate(0, first -> first < DEGREE, first -> first + ShardedNavigationPage.ADJACENCY_PER_PAGE)
            .mapToObj(first -> {
                var refs = IntStream.range(first, Math.min(first + ShardedNavigationPage.ADJACENCY_PER_PAGE, DEGREE))
                    .mapToObj(ShardedNavigationFileTest::target).toList();
                return kind == ShardedNavigationPage.Kind.INCOMING ? incoming(ORIGIN, first, refs)
                    : outgoing(ORIGIN, first, refs.stream().map(ref -> arc(ORIGIN, ref)).toList());
            });
    }

    private static ShardedNavigationPage.Outgoing outgoing(NavigationNodeRef owner, int first, List<NavigationPage.Arc> arcs) {
        return new ShardedNavigationPage.Outgoing(
            ShardedNavigationPage.Key.adjacency(owner, ShardedNavigationPage.Kind.OUTGOING, first), arcs);
    }

    private static ShardedNavigationPage.Incoming incoming(NavigationNodeRef owner, int first, List<NavigationNodeRef> refs) {
        return new ShardedNavigationPage.Incoming(
            ShardedNavigationPage.Key.adjacency(owner, ShardedNavigationPage.Kind.INCOMING, first), refs);
    }

    private static NavigationPage.Arc arc(NavigationNodeRef from, NavigationNodeRef to) {
        var position = position(to);
        return new NavigationPage.Arc(to, TraversalType.WALK, position.distanceTo(position(from)), List.of(position), List.of());
    }

    private static ShardedNavigationPage.Node node(NavigationNodeRef ref, long outgoing, long incoming) {
        return new ShardedNavigationPage.Node(new NavigationNode(ref.localId(), position(ref)), outgoing, incoming);
    }

    private static NavigationNodeRef target(int node) { return new NavigationNodeRef(COORDINATE, DENSE_SHARD, node); }

    private static Vec3 position(NavigationNodeRef ref) {
        return new Vec3(.25 + (ref.shard() * ShardedNavigationPage.NODES_PER_SHARD + ref.localId()) / 2_000d, 1, .5);
    }
}
