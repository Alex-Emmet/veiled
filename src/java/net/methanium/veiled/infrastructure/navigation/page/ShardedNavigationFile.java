package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.map.model.position.PositionRegion;

public final class ShardedNavigationFile implements AutoCloseable {
    private static final long MAGIC = 0x564e415650485931L;
    static final int HEADER_BYTES = 3 * Long.BYTES + ShardedNavigationDirectory.REF_BYTES;

    public record Arc(NavigationNode source, NavigationPage.Arc geometry) {
        public CompiledPathPiece piece() {
            return new CompiledPathPiece(source.position(), geometry.traversal(), geometry.cost(), geometry.passage(), geometry.portals());
        }
    }
    public record ReceivedPage(ShardedNavigationPage page, ShardedNavigationPage.Key successor) {
        public NavigationPageLookup lookup(NavigationAccounting accounting) {
            if (page != null) return new NavigationPageLookup.Available(new NavigationPageLease(page, accounting));
            return new NavigationPageLookup.Absent(successor == null ? null : successor.coordinate());
        }
    }

    public record EncodedPages(byte[] bytes, List<ShardedNavigationPage.Key> included) {}

    private final FileChannel file;
    private final long pageCount;
    private final ShardedNavigationDirectory.Ref directory;

    private ShardedNavigationFile(FileChannel file, long pageCount, ShardedNavigationDirectory.Ref directory) {
        this.file = file;
        this.pageCount = pageCount;
        this.directory = directory;
    }

    @FunctionalInterface
    public interface PageSink { void append(ShardedNavigationPage page) throws IOException; }

    @FunctionalInterface
    public interface PageProducer { void produce(PageSink sink) throws IOException; }

    public static String write(Path staging, Iterable<? extends ShardedNavigationPage> pages, Runnable checkpoint)
            throws IOException {
        return write(staging, sink -> {
            for (var page : pages) sink.append(page);
        }, checkpoint);
    }

    public static String write(Path staging, PageProducer producer, Runnable checkpoint) throws IOException {
        var writer = openWriter(staging, checkpoint);
        try (writer) {
            producer.produce(writer);
            return writer.finish();
        } catch (IOException | RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(staging), failure);
            throw failure;
        }
    }

    public static PageWriter openWriter(Path staging, Runnable checkpoint) throws IOException {
        var channel = FileChannel.open(staging, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try {
            channel.position(HEADER_BYTES);
            return new PageWriter(channel, checkpoint);
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(channel, failure);
            ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(staging), failure);
            throw failure;
        }
    }

    public static final class PageWriter implements PageSink, AutoCloseable {
        private final FileChannel channel;
        private final Runnable checkpoint;
        private final ShardedNavigationDirectory.Writer directory;
        private ShardedNavigationPage.Key previous;
        private long count;

        private PageWriter(FileChannel channel, Runnable checkpoint) {
            this.channel = channel;
            this.checkpoint = checkpoint;
            directory = new ShardedNavigationDirectory.Writer(channel, checkpoint);
        }

        @Override public void append(ShardedNavigationPage page) throws IOException {
            checkpoint.run();
            var key = page.key();
            if (previous != null && previous.compareTo(key) >= 0) throw invalid("Physical pages must be strictly ordered");
            var payload = ShardedNavigationPageCodec.encode(page, checkpoint);
            directory.append(key, ShardedNavigationDirectory.appendBytes(channel, payload, checkpoint));
            previous = key;
            count++;
        }

        public String finish() throws IOException {
            var root = directory.finish();
            long length = channel.position();
            var header = ByteBuffer.allocate(HEADER_BYTES).putLong(MAGIC).putLong(length).putLong(count);
            if (root != null) ShardedNavigationDirectory.writeRef(header, root);
            header.position(0);
            channel.position(0);
            PagedNavigationFile.writeFully(channel, header);
            checkpoint.run();
            channel.force(true);
            return NavigationBytes.contentHash(header.array(), checkpoint);
        }

        @Override public void close() throws IOException { channel.close(); }
    }

    public static ShardedNavigationFile open(Path path, String expectedIdentity, Runnable checkpoint) throws IOException {
        var file = FileChannel.open(path, StandardOpenOption.READ);
        try {
            var bytes = PagedNavigationFile.readFully(file, 0, HEADER_BYTES, checkpoint);
            if (!NavigationBytes.contentHash(bytes, checkpoint).equals(expectedIdentity))
                throw invalid("Physical root identity does not match");
            if (ByteBuffer.wrap(bytes).getLong() != MAGIC) throw invalid("Invalid sharded physical root");
            return decodeRoot(file, bytes, file.size());
        } catch (IOException | RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(file, failure);
            throw failure;
        }
    }

    static ShardedNavigationFile decodeRoot(FileChannel file, byte[] bytes, long sectorLength) throws IOException {
        var header = ByteBuffer.wrap(bytes, 0, HEADER_BYTES);
        header.getLong();
        long length = header.getLong();
        long count = header.getLong();
        if (length != sectorLength || count < 0 || count > (length - HEADER_BYTES) / ShardedNavigationPageCodec.MIN_BYTES)
            throw invalid("Invalid sharded physical extent");
        ShardedNavigationDirectory.Ref root = null;
        if (count == 0) {
            if (length != HEADER_BYTES) throw invalid("Empty physical directory has data");
            while (header.hasRemaining()) {
                if (header.get() != 0) throw invalid("Empty physical directory has a root");
            }
        } else {
            root = ShardedNavigationDirectory.readRef(header, length);
            if (root.length() != length - root.offset()) throw invalid("Unexpected data after physical directory");
        }
        return new ShardedNavigationFile(file, count, root);
    }

    static PhysicalRoutingHierarchy routingHierarchy(FileChannel file, int format, Runnable checkpoint) throws IOException {
        var bytes = PagedNavigationFile.readFully(file, 0, HEADER_BYTES, checkpoint);
        var physical = decodeRoot(file, bytes, file.size());
        return physical.routingHierarchy(format, checkpoint);
    }

    PhysicalRoutingHierarchy routingHierarchy(int format, Runnable checkpoint) throws IOException {
        var builder = new PhysicalRoutingHierarchy.Builder(format >= PagedNavigationFile.CROSSING_HIERARCHY_FORMAT, checkpoint);
        ShardedNavigationDirectory.visit(file, directory, (key, payload) ->
            builder.accept(decode(key, payload, checkpoint)), checkpoint);
        return builder.finish();
    }

    static void verifyStaged(FileChannel file, String identity, Runnable checkpoint) throws IOException {
        var bytes = PagedNavigationFile.readFully(file, 0, HEADER_BYTES, checkpoint);
        if (ByteBuffer.wrap(bytes).getLong() != MAGIC || !NavigationBytes.contentHash(bytes, checkpoint).equals(identity))
            throw invalid("Physical root identity does not match");
        decodeRoot(file, bytes, file.size());
    }

    public ShardedNavigationPage read(ShardedNavigationPage.Key key, Runnable checkpoint) throws IOException {
        var payload = ShardedNavigationDirectory.find(file, directory, key, checkpoint);
        return payload == null ? null : decode(key, payload, checkpoint);
    }

    public ReceivedPage lookup(ShardedNavigationPage.Key key, Runnable checkpoint) throws IOException {
        var result = ShardedNavigationDirectory.lookup(file, directory, key, checkpoint);
        var page = result.payload() == null ? null : ShardedNavigationPageCodec.decode(key, result.payload(), checkpoint);
        return new ReceivedPage(page, result.successor());
    }

    byte[] transfer(ShardedNavigationPage.Key key, Runnable checkpoint) throws IOException {
        return ShardedNavigationDirectory.transfer(file, directory, key, checkpoint);
    }

    byte[] transferBatch(ShardedNavigationPage.Key key, int budget, Runnable checkpoint) throws IOException {
        return transferBatch(key, budget, new BitSet(), checkpoint).bytes();
    }

    public EncodedPages transferBatch(ShardedNavigationPage.Key key, int budget, BitSet delivered, Runnable checkpoint) throws IOException {
        var neighbors = nearby(key, delivered, checkpoint);
        if (neighbors.isEmpty()) return new EncodedPages(transfer(key, checkpoint), List.of(key));
        var batch = ShardedNavigationDirectory.transferBatch(file, directory, key, neighbors, budget, checkpoint);
        return batch == null ? new EncodedPages(transfer(key, checkpoint), List.of(key)) : batch;
    }

    private List<ShardedNavigationPage.Key> nearby(ShardedNavigationPage.Key key, BitSet delivered, Runnable checkpoint)
            throws IOException {
        key.requirePhysical();
        if (key.kind() == ShardedNavigationPage.Kind.NODES || key.firstOrdinal() != 0) return List.of();
        if (!(read(ShardedNavigationPage.Key.nodes(key.coordinate(), key.shard()), checkpoint)
                instanceof ShardedNavigationPage.Nodes nodes) || key.localNode() >= nodes.size()) return List.of();

        var neighbors = new ArrayList<ShardedNavigationPage.Key>();
        var directions = key.kind() == ShardedNavigationPage.Kind.OUTGOING ? List.of(key.kind())
            : List.of(key.kind(), ShardedNavigationPage.Kind.OUTGOING);
        for (var kind : directions) {
            for (int distance = 0; distance < nodes.size(); distance++) {
                addNeighbor(key, nodes, kind, key.localNode() - distance, delivered, neighbors);
                if (distance != 0) addNeighbor(key, nodes, kind, key.localNode() + distance, delivered, neighbors);
            }
        }
        return neighbors;
    }

    public static ShardedNavigationPage.Key localityAnchor(List<ShardedNavigationPage.Key> requested) {
        for (var key : requested) {
            if (key.kind() != ShardedNavigationPage.Kind.NODES && key.firstOrdinal() == 0) return key;
        }
        return null;
    }

    public EncodedPages transferRequested(List<ShardedNavigationPage.Key> requested, int budget, Runnable checkpoint)
            throws IOException {
        requested.forEach(ShardedNavigationPage.Key::requirePhysical);
        var batch = ShardedNavigationDirectory.transferRequested(file, directory, requested, budget, checkpoint);
        return batch == null ? new EncodedPages(transfer(requested.getFirst(), checkpoint), List.of(requested.getFirst())) : batch;
    }

    public EncodedPages transferRequested(List<ShardedNavigationPage.Key> requested, int budget, BitSet delivered,
            Runnable checkpoint) throws IOException {
        var anchor = localityAnchor(requested);
        if (anchor == null) return transferRequested(requested, budget, checkpoint);
        var candidates = new ArrayList<>(requested);
        for (var neighbor : nearby(anchor, delivered, checkpoint)) {
            if (!requested.contains(neighbor)) candidates.add(neighbor);
        }
        return transferRequested(candidates, budget, checkpoint);
    }

    private static void addNeighbor(ShardedNavigationPage.Key requested, ShardedNavigationPage.Nodes nodes,
            ShardedNavigationPage.Kind kind, int local, BitSet delivered, List<ShardedNavigationPage.Key> neighbors) {
        if (local < 0 || local >= nodes.size()) return;
        if (kind == ShardedNavigationPage.Kind.OUTGOING && delivered.get(local)) return;
        var node = nodes.entries().get(local);
        if ((kind == ShardedNavigationPage.Kind.INCOMING ? node.incoming() : node.outgoing()) == 0) return;

        var ref = new NavigationNodeRef(requested.coordinate(), requested.shard(), local);
        var neighbor = ShardedNavigationPage.Key.adjacency(ref, kind, 0);
        if (!neighbor.equals(requested)) neighbors.add(neighbor);
    }

    ReceivedPage receive(ShardedNavigationPage.Key key, byte[] transfer, Runnable checkpoint) throws IOException {
        var received = ShardedNavigationDirectory.receive(directory, key, transfer, checkpoint);
        var page = received.payload() == null ? null : ShardedNavigationPageCodec.decode(key, received.payload(), checkpoint);
        return new ReceivedPage(page, received.successor());
    }

    List<ReceivedPage> receiveBatch(ShardedNavigationPage.Key key, byte[] transfer, Runnable checkpoint) throws IOException {
        return receiveBatch(key, null, transfer, checkpoint);
    }

    List<ReceivedPage> receiveBatch(ShardedNavigationPage.Key key, List<ShardedNavigationPage.Key> requested,
            byte[] transfer, Runnable checkpoint) throws IOException {
        if (!ShardedNavigationDirectory.batched(transfer)) return List.of(receive(key, transfer, checkpoint));
        var batch = ShardedNavigationDirectory.receiveBatch(directory, key, requested, transfer, checkpoint);
        var decoded = new ArrayList<ReceivedPage>(batch.size());
        for (var page : batch) {
            decoded.add(new ReceivedPage(ShardedNavigationPageCodec.decode(page.key(), page.payload(), checkpoint), null));
        }
        return List.copyOf(decoded);
    }

    public NavigationPageId coordinateAtOrAfter(NavigationPageId coordinate, Runnable checkpoint) throws IOException {
        var key = ShardedNavigationDirectory.atOrAfter(file, directory, ShardedNavigationPage.Key.nodes(coordinate, 0), checkpoint);
        if (key == null) return null;
        if (key.kind() != ShardedNavigationPage.Kind.NODES || key.shard() != 0)
            throw invalid("Physical coordinate lacks its first node shard");
        return key.coordinate();
    }

    public long nodeShardStorageOffset(NavigationPageId coordinate, long shard, Runnable checkpoint) throws IOException {
        var key = ShardedNavigationPage.Key.nodes(coordinate, shard);
        var payload = ShardedNavigationDirectory.find(file, directory, key, checkpoint);
        if (payload == null) throw invalid("Missing physical node shard");
        return payload.offset();
    }

    public ShardedNavigationPage.Node node(NavigationNodeRef ref, Runnable checkpoint) throws IOException {
        if (!(read(ShardedNavigationPage.Key.nodes(ref.page(), ref.shard()), checkpoint) instanceof ShardedNavigationPage.Nodes nodes)
                || ref.localId() >= nodes.entries().size())
            throw invalid("Missing physical node");
        return nodes.entries().get(ref.localId());
    }

    public Arc arc(PhysicalArcRef witness, Runnable checkpoint) throws IOException {
        var source = node(witness.from(), checkpoint);
        if (witness.outgoingOrdinal() >= source.outgoing()) throw invalid("Physical arc ordinal exceeds node degree");
        var key = ShardedNavigationPage.Key.adjacency(witness.from(), ShardedNavigationPage.Kind.OUTGOING, witness.outgoingOrdinal());
        if (!(read(key, checkpoint) instanceof ShardedNavigationPage.Outgoing arcs)
                || arcs.size() != continuationSize(source.outgoing(), key.firstOrdinal()))
            throw invalid("Missing or incomplete outgoing physical adjacency");
        int local = Math.toIntExact(witness.outgoingOrdinal() - key.firstOrdinal());
        var arc = arcs.entries().get(local);
        try {
            arc.validateEndpoints(source.geometry(), node(arc.target(), checkpoint).geometry());
        } catch (IllegalArgumentException failure) {
            throw new InvalidNavigationArtifactException("Physical arc geometry differs from its endpoints", failure);
        }
        return new Arc(source.geometry(), arc);
    }

    public void validatePageStructure(Runnable checkpoint) throws IOException {
        validate(null, null, checkpoint);
    }

    NavigationNodeRef validate(PositionRegion origin, ShardedNavigationRelationships relationships, Runnable checkpoint)
            throws IOException {
        var validation = new ShardedNavigationPageValidation(pageCount, origin);
        ShardedNavigationDirectory.visit(file, directory, (key, payload) -> {
            var page = decode(key, payload, checkpoint);
            validation.accept(page, payload.offset(), payload.length());
            if (relationships != null) relationships.accept(page);
        }, checkpoint);
        validation.finish();
        return validation.origin();
    }

    long pageStorageOffset(ShardedNavigationPage.Key key, Runnable checkpoint) throws IOException {
        var payload = ShardedNavigationDirectory.find(file, directory, key, checkpoint);
        if (payload == null) throw invalid("Missing physical page");
        return payload.offset();
    }

    static int continuationSize(long total, long first) {
        return Math.toIntExact(Math.min(ShardedNavigationPage.ADJACENCY_PER_PAGE, total - first));
    }

    private ShardedNavigationPage decode(ShardedNavigationPage.Key key, ShardedNavigationDirectory.Ref payload,
            Runnable checkpoint) throws IOException {
        return ShardedNavigationPageCodec.decode(key,
            ShardedNavigationDirectory.authenticated(file, payload, checkpoint), checkpoint);
    }

    static InvalidNavigationArtifactException invalid(String reason) { return new InvalidNavigationArtifactException(reason); }

    @Override public void close() throws IOException { file.close(); }
}
