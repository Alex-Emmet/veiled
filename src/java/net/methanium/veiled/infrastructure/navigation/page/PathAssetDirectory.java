package net.methanium.veiled.infrastructure.navigation.page;

import static net.methanium.veiled.hosting.catalogue.archive.PackageHashes.merkleBranch;
import static net.methanium.veiled.hosting.catalogue.archive.PackageHashes.merkleLeaf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.IntFunction;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetAddress;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathCatalogue;
import net.methanium.veiled.infrastructure.navigation.path.PathPortalDigest;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDefinitionDigest;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class PathAssetDirectory {
    private static final int HASH_BYTES = 32;
    private static final int DESCRIPTOR_BYTES = 8 + 8 + 4 + HASH_BYTES;
    private static final int MAX_ASSETS = 1 << 18;
    static final int ROOT_BYTES = 2 * Long.BYTES + Integer.BYTES + 3 * HASH_BYTES;
    static final int MAX_TRANSFER_BYTES = PathAssetCodec.MAX_BYTES + DESCRIPTOR_BYTES + Integer.BYTES + 18 * HASH_BYTES;
    private static final byte[] STRAIGHT_CONTRACT = digest(NavigationMetadata.AUTHORED_PATH_SEMANTICS.getBytes(StandardCharsets.US_ASCII));
    private static final byte[] ROUTED_CONTRACT = digest(NavigationMetadata.ROUTED_OVERLAY_SEMANTICS.getBytes(StandardCharsets.US_ASCII));
    private static final byte[] SHARDED_CONTRACT = digest(NavigationMetadata.SHARDED_ROUTED_SEMANTICS.getBytes(StandardCharsets.US_ASCII));
    private static final byte[] EMPTY_HASH = digest(new byte[] {2});
    private static final String EMPTY_PATHS = PathDefinitionDigest.of(PathNetworkDefinition.EMPTY);

    record Root(long length, long directory, int count, byte[] hash, String pathDigest) {}
    record Descriptor(long key, long offset, int bytes, byte[] hash) {}

    private PathAssetDirectory() {}

    static List<ValidationIssue> seal(Path artifact, PathNetworkDefinition source, PagedNavigationFile.PathProducer producer,
            int format, Runnable checkpoint) throws IOException {
        try (var file = FileChannel.open(artifact, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            byte[] header = PagedNavigationFile.readFully(file, 0, PagedNavigationFile.HEADER_BYTES, checkpoint);
            if (PagedNavigationFile.version(header) != PagedNavigationFile.HISTORICAL_FORMAT || file.size() != PagedNavigationFile.physicalLength(header))
                throw new InvalidNavigationArtifactException("Invalid physical section for authored navigation");
            file.position(file.size());
            var writer = new Writer(file, format, checkpoint);
            List<ValidationIssue> issues = producer.compile(writer);
            writer.finish(source);
            checkpoint.run();
            file.position(Integer.BYTES);
            PagedNavigationFile.writeFully(file, ByteBuffer.allocate(Integer.BYTES).putInt(format).flip());
            file.force(true);
            return issues;
        }
    }

    static final class Writer implements PathNetworkCompiler.Output {
        private final FileChannel file;
        private final Runnable checkpoint;
        private final int format;
        private final List<byte[]> entries = new ArrayList<>();
        private final List<PathCatalogue.Connection> connections = new ArrayList<>();
        private final List<PathCatalogue.Terminal> terminals = new ArrayList<>();
        private List<CompiledPathNetwork.Point> points = List.of();

        Writer(FileChannel file, int format, Runnable checkpoint) {
            this.file = file;
            this.format = format;
            this.checkpoint = checkpoint;
        }

        @Override public void points(List<CompiledPathNetwork.Point> value) {
            points = List.copyOf(value);
        }

        @Override public void connection(CompiledPathNetwork.Connection route) throws IOException {
            if (format != PagedNavigationFile.STRAIGHT_PATH_FORMAT) throw invalid("Missing physical connection witnesses");
            if (route.pieces().stream().anyMatch(piece -> piece.traversal() != TraversalType.WALK))
                throw invalid("Straight authored connections require walking pieces");
            int owner = connections.size();
            int pieces = route.pieces().size();
            connections.add(new PathCatalogue.Connection(route.linkId(), route.fromId(), route.toId(),
                route.cost(), pieces, chunks(pieces), PathPortalDigest.ofPieces(route.pieces())));
            appendChunks(file, entries, route.pieces(), index -> new PathAssetKey.ConnectionChunk(owner, index), checkpoint);
        }

        @Override public void terminal(CompiledPathNetwork.Terminal route) throws IOException {
            if (format != PagedNavigationFile.STRAIGHT_PATH_FORMAT) throw invalid("Missing physical terminal witnesses");
            int owner = terminals.size();
            if (owner == PathAssetCodec.MAX_TERMINALS) throw invalid("Too many path terminal approaches");
            int pieces = route.pieces().size();
            var endpoint = pieces == 0 ? route.boundEndpoint() : route.pieces().getLast().to();
            terminals.add(new PathCatalogue.Terminal(route.pointId(), route.destination(), route.target(), endpoint,
                route.cost(), pieces, chunks(pieces), PathPortalDigest.ofPieces(route.pieces())));
            appendChunks(file, entries, route.pieces(), index -> new PathAssetKey.TerminalChunk(owner, index), checkpoint);
        }

        @Override public void routedConnection(UUID link, CompiledPathNetwork.Point from, CompiledPathNetwork.Point to,
                PathNetworkCompiler.RouteSteps steps) throws IOException {
            int owner = connections.size();
            var route = writeRoute(from.position(), steps, index -> new PathAssetKey.ConnectionChunk(owner, index));
            if (!to.position().equals(route.endpoint)) throw invalid("Wrong routed connection endpoint");
            connections.add(new PathCatalogue.Connection(link, from.id(), to.id(), route.cost, route.count,
                route.chunks, PathPortalDigest.ofPositions(route.portals)));
        }

        @Override public void routedTerminal(CompiledPathNetwork.Point point, DestinationKey destination, PositionRegion target,
                PathNetworkCompiler.RouteSteps steps) throws IOException {
            int owner = terminals.size();
            if (owner == PathAssetCodec.MAX_TERMINALS) throw invalid("Too many path terminal approaches");
            var route = writeRoute(point.position(), steps, index -> new PathAssetKey.TerminalChunk(owner, index));
            terminals.add(new PathCatalogue.Terminal(point.id(), destination, target, route.endpoint, route.cost,
                route.count, route.chunks, PathPortalDigest.ofPositions(route.portals)));
        }

        private RouteWriter writeRoute(Vec3 start, PathNetworkCompiler.RouteSteps steps, IntFunction<PathAssetKey> key)
                throws IOException {
            if (!PagedNavigationFile.routedPaths(format)) throw invalid("Cannot write routed paths to a straight artifact");
            var writer = new RouteWriter(start, key);
            steps.writeTo(writer);
            writer.flush();
            return writer;
        }

        private final class RouteWriter implements PathNetworkCompiler.RouteSink {
            private final IntFunction<PathAssetKey> key;
            private final List<CompiledPathPiece> pieces = new ArrayList<>(PathAssetCodec.PIECES_PER_CHUNK);
            private final List<PhysicalArcRef> witnesses = new ArrayList<>(PathAssetCodec.PIECES_PER_CHUNK);
            private final HashSet<BlockPos> portals = new HashSet<>();
            private Vec3 endpoint;
            private double cost;
            private int count;
            private int chunks;

            RouteWriter(Vec3 start, IntFunction<PathAssetKey> key) {
                this.endpoint = start;
                this.key = key;
            }

            @Override public void accept(PhysicalArcRef arc, CompiledPathPiece piece) throws IOException {
                if (!endpoint.equals(piece.from())) throw invalid("Discontinuous routed passage");
                endpoint = piece.to();
                cost += piece.cost();
                count = Math.incrementExact(count);
                portals.addAll(piece.portals());
                pieces.add(piece);
                witnesses.add(arc);
                if (pieces.size() == PathAssetCodec.PIECES_PER_CHUNK) flush();
            }

            void flush() throws IOException {
                if (pieces.isEmpty()) return;
                append(file, entries, key.apply(chunks++),
                    PathAssetCodec.encodeChunk(pieces, witnesses, format == PagedNavigationFile.SHARDED_ROUTED_FORMAT, checkpoint),
                    checkpoint);
                pieces.clear();
                witnesses.clear();
            }
        }

        void finish(PathNetworkDefinition source) throws IOException {
            if (!points.isEmpty()) {
                append(file, entries, new PathAssetKey.Catalogue(),
                    PathAssetCodec.encodeCatalogue(new PathCatalogue(points, connections, terminals),
                        format == PagedNavigationFile.SHARDED_ROUTED_FORMAT, checkpoint), checkpoint);
                entries.addFirst(entries.removeLast());
            }
            long directory = file.position();
            byte[] hash = writeDirectory(file, entries, checkpoint);
            long length = Math.addExact(file.position(), ROOT_BYTES);
            var encoded = ByteBuffer.allocate(ROOT_BYTES);
            encoded.putLong(length).putLong(directory).putInt(entries.size()).put(contract(format)).put(hash)
                .put(HexFormat.of().parseHex(PathDefinitionDigest.of(source)));
            PagedNavigationFile.writeFully(file, encoded.flip());
        }
    }

    private static int chunks(int pieces) {
        return Math.ceilDiv(pieces, PathAssetCodec.PIECES_PER_CHUNK);
    }

    private static void appendChunks(FileChannel file, List<byte[]> entries, List<CompiledPathPiece> pieces,
            IntFunction<PathAssetKey> key, Runnable checkpoint) throws IOException {
        for (int index = 0; index < chunks(pieces.size()); index++) {
            int from = index * PathAssetCodec.PIECES_PER_CHUNK;
            int to = Math.min(pieces.size(), from + PathAssetCodec.PIECES_PER_CHUNK);
            append(file, entries, key.apply(index), PathAssetCodec.encodeChunk(pieces.subList(from, to), List.of(), checkpoint), checkpoint);
        }
    }

    private static void append(FileChannel file, List<byte[]> entries, PathAssetKey key, byte[] payload, Runnable checkpoint)
            throws IOException {
        if (entries.size() == MAX_ASSETS || payload.length > PathAssetCodec.MAX_BYTES)
            throw new InvalidNavigationArtifactException("Authored navigation exceeds artifact limits");
        long offset = file.position();
        PagedNavigationFile.writeFully(file, ByteBuffer.wrap(payload));
        entries.add(ByteBuffer.allocate(DESCRIPTOR_BYTES).putLong(PathAssetAddress.encode(key)).putLong(offset)
            .putInt(payload.length).put(payloadDigest(payload, checkpoint)).array());
    }

    private static byte[] writeDirectory(FileChannel file, List<byte[]> entries, Runnable checkpoint) throws IOException {
        if (entries.isEmpty()) return EMPTY_HASH;
        int leaves = leaves(entries.size());
        var tree = new byte[leaves * 2][];
        for (int i = 0; i < leaves; i++) {
            checkpoint.run();
            if (i < entries.size()) {
                byte[] entry = entries.get(i);
                PagedNavigationFile.writeFully(file, ByteBuffer.wrap(entry));
                tree[leaves + i] = merkleLeaf(entry);
            } else {
                tree[leaves + i] = EMPTY_HASH;
            }
        }
        for (int i = leaves - 1; i > 0; i--) {
            checkpoint.run();
            tree[i] = merkleBranch(tree[2 * i], tree[2 * i + 1]);
        }
        for (int i = 1; i < tree.length; i++) {
            checkpoint.run();
            PagedNavigationFile.writeFully(file, ByteBuffer.wrap(tree[i]));
        }
        return tree[1];
    }

    private static byte[] contract(int format) {
        return switch (format) {
            case PagedNavigationFile.SHARDED_ROUTED_FORMAT -> SHARDED_CONTRACT;
            case PagedNavigationFile.ROUTED_OVERLAY_FORMAT -> ROUTED_CONTRACT;
            default -> STRAIGHT_CONTRACT;
        };
    }

    static Root decodeRoot(ByteBuffer in, long physicalLength, long fileLength, int format) throws IOException {
        long length = in.getLong();
        long directory = in.getLong();
        int count = in.getInt();
        byte[] contract = new byte[HASH_BYTES];
        byte[] hash = new byte[HASH_BYTES];
        byte[] source = new byte[HASH_BYTES];
        in.get(contract).get(hash).get(source);
        String pathDigest = HexFormat.of().formatHex(source);
        if (length != fileLength || physicalLength < PagedNavigationFile.HEADER_BYTES || length < ROOT_BYTES)
            throw invalid("Invalid authored navigation file extent");
        long end = length - ROOT_BYTES;
        if (end < physicalLength || directory < physicalLength || directory > end
                || count < 0 || count > MAX_ASSETS || !Arrays.equals(contract, contract(format))
                || (count == 0) != pathDigest.equals(EMPTY_PATHS)
                || count == 0 && (directory != physicalLength || !Arrays.equals(hash, EMPTY_HASH))) {
            throw invalid("Invalid authored navigation root");
        }
        long directoryBytes = count == 0 ? 0 : (long) count * DESCRIPTOR_BYTES + (2L * leaves(count) - 1) * HASH_BYTES;
        if (directoryBytes != end - directory) throw invalid("Invalid authored navigation directory extent");
        return new Root(length, directory, count, hash, pathDigest);
    }

    static byte[] transfer(FileChannel file, Root root, long physicalLength, PathAssetKey key, Runnable checkpoint)
            throws IOException {
        long address = PathAssetAddress.encode(key);
        int low = 0;
        int high = root.count() - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            byte[] entry = entry(file, root, mid, checkpoint);
            long candidate = ByteBuffer.wrap(entry).getLong();
            if (candidate < address) low = mid + 1;
            else if (candidate > address) high = mid - 1;
            else return transferAt(file, root, physicalLength, mid, entry, checkpoint);
        }
        throw invalid("Missing authored navigation asset");
    }

    private static byte[] transferAt(FileChannel file, Root root, long physicalLength, int index, byte[] entry,
            Runnable checkpoint) throws IOException {
        var descriptor = descriptor(entry, root, physicalLength);
        int leaves = leaves(root.count());
        long tree = root.directory() + (long) root.count() * DESCRIPTOR_BYTES;
        var out = new ByteArrayOutputStream();
        out.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(index).array());
        out.writeBytes(entry);
        for (int node = leaves + index; node > 1; node >>>= 1) {
            out.writeBytes(PagedNavigationFile.readFully(file, tree + ((node ^ 1) - 1L) * HASH_BYTES, HASH_BYTES, checkpoint));
        }
        out.writeBytes(PagedNavigationFile.readFully(file, descriptor.offset(), descriptor.bytes(), checkpoint));
        return out.toByteArray();
    }

    static byte[] receive(Root root, long physicalLength, PathAssetKey key, byte[] transfer, Runnable checkpoint) throws IOException {
        if (root.count() == 0 || transfer.length > MAX_TRANSFER_BYTES || transfer.length < Integer.BYTES + DESCRIPTOR_BYTES)
            throw invalid("Invalid authored navigation transfer extent");
        var in = ByteBuffer.wrap(transfer);
        int index = in.getInt();
        if (index < 0 || index >= root.count()) throw invalid("Invalid authored navigation proof index");
        var entry = new byte[DESCRIPTOR_BYTES];
        in.get(entry);
        var descriptor = descriptor(entry, root, physicalLength);
        int leaves = leaves(root.count());
        int levels = Integer.numberOfTrailingZeros(leaves);
        if (descriptor.key() != PathAssetAddress.encode(key) || descriptor.bytes() != in.remaining() - levels * HASH_BYTES)
            throw invalid("Invalid authored navigation asset proof");
        byte[] hash = merkleLeaf(entry);
        var sibling = new byte[HASH_BYTES];
        for (int node = leaves + index; node > 1; node >>>= 1) {
            in.get(sibling);
            hash = (node & 1) == 0 ? merkleBranch(hash, sibling) : merkleBranch(sibling, hash);
        }
        if (!Arrays.equals(hash, root.hash())) throw invalid("Authored navigation asset proof mismatch");
        var payload = new byte[descriptor.bytes()];
        in.get(payload);
        if (!Arrays.equals(payloadDigest(payload, checkpoint), descriptor.hash())) throw invalid("Authored navigation payload mismatch");
        return payload;
    }

    static final class Reader {
        private final FileChannel file;
        private final Root root;
        private final long physicalLength;
        private final Runnable checkpoint;
        private int index = 1;
        private long offset;
        private long catalogueOffset;

        Reader(FileChannel file, Root root, long physicalLength, Runnable checkpoint) {
            this.file = file;
            this.root = root;
            this.physicalLength = physicalLength;
            this.checkpoint = checkpoint;
            offset = physicalLength;
        }

        byte[] read(PathAssetKey key) throws IOException {
            if (key instanceof PathAssetKey.Catalogue) {
                byte[] entry = entry(file, root, 0, checkpoint);
                var descriptor = descriptor(entry, root, physicalLength);
                catalogueOffset = descriptor.offset();
                if (descriptor.bytes() != root.directory() - catalogueOffset) throw invalid("Invalid authored catalogue extent");
                return receive(root, physicalLength, key, transferAt(file, root, physicalLength, 0, entry, checkpoint), checkpoint);
            }
            if (index >= root.count()) throw invalid("Truncated authored navigation directory");
            var entry = entry(file, root, index, checkpoint);
            var descriptor = descriptor(entry, root, physicalLength);
            if (descriptor.offset() != offset) throw invalid("Noncontiguous authored navigation asset");
            byte[] payload = receive(root, physicalLength, key, transferAt(file, root, physicalLength, index, entry, checkpoint), checkpoint);
            index++;
            offset += payload.length;
            return payload;
        }

        void finish() throws IOException {
            if (index != root.count() || offset != catalogueOffset) throw invalid("Unreferenced authored navigation data");
            validateTree();
        }

        private void validateTree() throws IOException {
            int leaves = leaves(root.count());
            long tree = root.directory() + (long) root.count() * DESCRIPTOR_BYTES;
            for (int node = 1; node < leaves * 2; node++) {
                checkpoint.run();
                byte[] expected;
                if (node < leaves) expected = merkleBranch(nodeHash(tree, node * 2), nodeHash(tree, node * 2 + 1));
                else if (node - leaves < root.count()) expected = merkleLeaf(entry(file, root, node - leaves, checkpoint));
                else expected = EMPTY_HASH;
                if (!Arrays.equals(nodeHash(tree, node), expected)) throw invalid("Invalid authored navigation hash tree");
            }
            if (!Arrays.equals(nodeHash(tree, 1), root.hash())) throw invalid("Invalid authored navigation directory root");
        }

        private byte[] nodeHash(long tree, int node) throws IOException {
            return PagedNavigationFile.readFully(file, tree + (node - 1L) * HASH_BYTES, HASH_BYTES, checkpoint);
        }
    }

    private static byte[] entry(FileChannel file, Root root, int index, Runnable checkpoint) throws IOException {
        return PagedNavigationFile.readFully(file, root.directory() + (long) index * DESCRIPTOR_BYTES, DESCRIPTOR_BYTES, checkpoint);
    }

    private static Descriptor descriptor(byte[] entry, Root root, long physicalLength) throws IOException {
        var buffer = ByteBuffer.wrap(entry);
        long key = buffer.getLong();
        long offset = buffer.getLong();
        int bytes = buffer.getInt();
        byte[] hash = new byte[HASH_BYTES];
        buffer.get(hash);
        if (offset < physicalLength || offset > root.directory() || bytes <= 0 || bytes > PathAssetCodec.MAX_BYTES
                || bytes > root.directory() - offset) throw invalid("Invalid authored navigation payload extent");
        return new Descriptor(key, offset, bytes, hash);
    }

    private static int leaves(int count) { return count == 1 ? 1 : Integer.highestOneBit(count - 1) << 1; }

    private static byte[] digest(byte[] input) {
        return PackageHashes.sha256Digest().digest(input);
    }

    private static byte[] payloadDigest(byte[] payload, Runnable checkpoint) {
        var hash = PackageHashes.sha256Digest();
        for (int start = 0; start < payload.length; start += 64 * 1024) {
            checkpoint.run();
            hash.update(payload, start, Math.min(payload.length - start, 64 * 1024));
        }
        return hash.digest();
    }

    private static InvalidNavigationArtifactException invalid(String message) {
        return new InvalidNavigationArtifactException(message);
    }
}
