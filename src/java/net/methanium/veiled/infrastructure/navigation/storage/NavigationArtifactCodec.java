package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.spatial.navigation.format.NavigationFormat;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import static net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting.Kind.*;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class NavigationArtifactCodec {
    private static final int MAGIC = 0x564e4731;
    public static final int FORMAT_VERSION = 3;
    public static final String SEMANTICS = "navigation-movement-v1";
    public static final int MAX_BYTES = NavigationFormat.MAX_LEGACY_BYTES;
    private static final long MAX_DECODED_BYTES = 512L * 1024 * 1024;
    public record DecodePolicy(long nodes, long edges, long passagePoints, long portalReferences, long work, long inflatedBytes) {
        public DecodePolicy {
            if (nodes < 0 || edges < 0 || passagePoints < 0 || portalReferences < 0 || work < 0
                    || inflatedBytes < 0 || inflatedBytes > MAX_DECODED_BYTES)
                throw new IllegalArgumentException("Invalid navigation decode policy");
        }
    }

    public static final DecodePolicy DEFAULT_POLICY = new DecodePolicy(
        NavigationGraphValidator.MAX_NODES, NavigationGraphValidator.MAX_EDGES,
        8_000_000, 8_000_000, 16_000_000, MAX_DECODED_BYTES);

    private NavigationArtifactCodec() {}
    public static String hash(byte[] bytes) {
        return HexFormat.of().formatHex(NavigationBytes.digest(bytes, bytes.length));
    }
    public static byte[] encode(NavigationGraph graph) throws IOException {
        var bytes = new EncodedOutput();
        try (var output = new DataOutputStream(limitedOutput(new GZIPOutputStream(limitedOutput(bytes, MAX_BYTES - 32)), MAX_DECODED_BYTES))) {
            output.writeInt(MAGIC); output.writeInt(FORMAT_VERSION); output.writeLong(graph.revision()); output.writeUTF(graph.movementProfile());
            output.writeInt(graph.portals().size());
            for (var portal : graph.portals()) output.writeLong(portal.asLong());
            output.writeInt(graph.nodes().size());
            for (var node : graph.nodes()) { output.writeByte(node.kind().id()); writePoint(output, node.position()); }
            for (var edges : graph.adjacency()) {
                output.writeInt(edges.size());
                for (var edge : edges) {
                    output.writeInt(edge.to()); output.writeByte(edge.traversal().id()); output.writeDouble(edge.cost());
                    output.writeByte(edge.passage().size());
                    for (var point : edge.passage()) writePoint(output, point);
                    output.writeByte(edge.portals().size());
                    for (var portal : edge.portals()) output.writeInt(portal);
                }
            }
        }
        bytes.appendChecksum();
        return bytes.toByteArray();
    }
    // The returned lease owns the encoded storage on success. The caller owns it on failure.
    public static LoadedNavigationArtifact decode(NavigationBytes encoded, boolean prepared, NavigationAccounting accounting,
            DecodePolicy policy) throws IOException {
        return decode(encoded, prepared, accounting, policy, () -> {});
    }

    public static LoadedNavigationArtifact decode(NavigationBytes encoded, boolean prepared, NavigationAccounting accounting,
            DecodePolicy policy, Runnable checkpoint) throws IOException {
        var shape = preflight(encoded, policy, checkpoint);
        var retained = accounting.retain(GRAPH_UNITS, shape.graphUnits() + (prepared ? shape.indexUnits() : 0));
        boolean transferred = false;
        try (var scratch = accounting.retain(TEMPORARY_UNITS, shape.builderUnits(prepared))) {
            var decoded = parse(encoded, policy, true, checkpoint);
            if (!shape.equals(decoded.shape())) throw new InvalidNavigationArtifactException("Navigation shape changed during decode");
            var indexes = prepared ? PreparedNavigationGraph.build(decoded.graph(), checkpoint) : null;
            if (indexes != null) retained.reduceTo(shape.graphUnits() + indexes.indexShape().units());
            encoded.hash(checkpoint);
            checkInterrupted(checkpoint);
            var lease = new LoadedNavigationArtifact(decoded.graph(), indexes, shape, encoded, accounting, retained);
            transferred = true;
            return lease;
        } finally {
            if (!transferred) retained.close();
        }
    }

    public static LoadedNavigationArtifact decode(byte[] bytes) throws IOException {
        var accounting = new NavigationAccounting();
        try (var encoded = NavigationBytes.copyOf(bytes, accounting)) {
            return decode(encoded, false, accounting, DEFAULT_POLICY);
        }
    }

    public static NavigationShape preflight(NavigationBytes encoded, DecodePolicy policy) throws IOException {
        return preflight(encoded, policy, () -> {});
    }

    private static NavigationShape preflight(NavigationBytes encoded, DecodePolicy policy, Runnable checkpoint) throws IOException {
        checkInterrupted(checkpoint);
        if (!encoded.checksumMatches(checkpoint)) throw new InvalidNavigationArtifactException("Navigation checksum mismatch");
        return parse(encoded, policy, false, checkpoint).shape();
    }

    static boolean hasCurrentHeader(InputStream compressed) throws IOException {
        try (var input = new DataInputStream(new GZIPInputStream(compressed))) {
            return hasCurrentHeader(input);
        }
    }

    static long encodedRevision(InputStream compressed) throws IOException {
        try (var input = new DataInputStream(new GZIPInputStream(compressed))) {
            if (!hasCurrentHeader(input)) throw new InvalidNavigationArtifactException("Unsupported navigation format");
            return input.readLong();
        }
    }

    private static boolean hasCurrentHeader(DataInputStream input) throws IOException {
        return input.readInt() == MAGIC && input.readInt() == FORMAT_VERSION;
    }

    private record Parsed(NavigationShape shape, NavigationGraph graph) {}

    private static Parsed parse(NavigationBytes encoded, DecodePolicy policy, boolean materialize, Runnable checkpoint) throws IOException {
        try (var limited = new InflatedInput(encoded, policy.inflatedBytes(), checkpoint);
             var input = new DataInputStream(new BufferedInputStream(limited))) {
            if (!hasCurrentHeader(input))
                throw new InvalidNavigationArtifactException("Unsupported navigation format");
            long revision = input.readLong();
            String profile = input.readUTF();
            if (revision < 0 || !net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile.supported(profile))
                throw new InvalidNavigationArtifactException("Invalid navigation graph header");

            int portalCount = count(input.readInt(), 65536);
            long work = addWithin(0, portalCount, policy.work(), "parse work");
            var portals = materialize ? new ArrayList<BlockPos>(portalCount) : null;
            for (int i = 0; i < portalCount; i++) {
                if ((i & 255) == 0) checkInterrupted(checkpoint);
                long position = input.readLong();
                if (materialize) portals.add(BlockPos.of(position));
            }

            int nodeCount = count(input.readInt(), NavigationGraphValidator.MAX_NODES);
            addWithin(0, nodeCount, policy.nodes(), "nodes");
            work = addWithin(work, nodeCount * 2L, policy.work(), "parse work");
            var nodes = materialize ? new ArrayList<NavigationNode>(nodeCount) : null;
            for (int i = 0; i < nodeCount; i++) {
                if ((i & 255) == 0) checkInterrupted(checkpoint);
                var kind = NavigationNodeKind.fromId(input.readUnsignedByte());
                var point = readPoint(input, materialize);
                if (materialize) nodes.add(new NavigationNode(i, point, kind));
            }

            var adjacency = materialize ? new ArrayList<List<NavigationEdge>>(nodeCount) : null;
            long edgeTotal = 0, pointTotal = 0, referenceTotal = 0, rows = 0, portalLists = 0;
            for (int i = 0; i < nodeCount; i++) {
                checkInterrupted(checkpoint);
                int edgeCount = count(input.readInt(), (int) Math.min(256, NavigationGraphValidator.MAX_EDGES - edgeTotal));
                edgeTotal = addWithin(edgeTotal, edgeCount, policy.edges(), "edges");
                work = addWithin(work, edgeCount, policy.work(), "parse work");
                if (edgeCount > 0) rows++;
                var edges = materialize && edgeCount != 0 ? new ArrayList<NavigationEdge>(edgeCount) : null;
                for (int j = 0; j < edgeCount; j++) {
                    int to = input.readInt();
                    var traversal = TraversalType.fromId(input.readUnsignedByte());
                    double cost = input.readDouble();
                    if (to < 0 || to >= nodeCount || !Double.isFinite(cost) || cost <= 0)
                        throw new InvalidNavigationArtifactException("Invalid navigation edge");

                    int points = count(input.readUnsignedByte(), 4);
                    if (points == 0) throw new InvalidNavigationArtifactException("Empty navigation passage");
                    pointTotal = addWithin(pointTotal, points, policy.passagePoints(), "passage points");
                    work = addWithin(work, points, policy.work(), "parse work");
                    var passage = materialize ? new ArrayList<Vec3>(points) : null;
                    for (int p = 0; p < points; p++) {
                        var point = readPoint(input, materialize);
                        if (materialize) passage.add(point);
                    }

                    int required = count(input.readUnsignedByte(), 16);
                    referenceTotal = addWithin(referenceTotal, required, policy.portalReferences(), "portal references");
                    work = addWithin(work, required, policy.work(), "parse work");
                    if (required > 0) portalLists++;
                    var access = materialize && required > 0 ? new ArrayList<Integer>(required) : null;
                    for (int p = 0; p < required; p++) {
                        int portal = input.readInt();
                        if (portal < 0 || portal >= portalCount)
                            throw new InvalidNavigationArtifactException("Invalid navigation portal reference");
                        if (materialize) access.add(portal);
                    }
                    if (materialize) edges.add(new NavigationEdge(i, to, traversal, cost, passage, access == null ? List.of() : access));
                }
                if (materialize) adjacency.add(edges == null ? List.of() : edges);
            }

            if (input.read() != -1) throw new InvalidNavigationArtifactException("Trailing navigation data");
            var shape = new NavigationShape(nodeCount, edgeTotal, pointTotal, referenceTotal, portalCount,
                nodeCount, rows, portalLists, limited.consumed);
            return new Parsed(shape, materialize ? new NavigationGraph(revision, profile, nodes, adjacency, portals, checkpoint) : null);
        } catch (EOFException | UTFDataFormatException | ZipException | IllegalArgumentException failure) {
            throw new InvalidNavigationArtifactException("Invalid navigation graph", failure);
        }
    }

    static long addWithin(long used, long addition, long limit, String field) throws InvalidNavigationArtifactException {
        if (used < 0 || addition < 0 || used > limit || addition > limit - used)
            throw new InvalidNavigationArtifactException("Navigation exceeds the supported " + field + " limit");
        return used + addition;
    }

    private static int count(int count, int maximum) throws InvalidNavigationArtifactException {
        if (count < 0 || count > maximum) throw new InvalidNavigationArtifactException("Invalid navigation count");
        return count;
    }

    private static void writePoint(DataOutput output, Vec3 point) throws IOException {
        output.writeDouble(point.x); output.writeDouble(point.y); output.writeDouble(point.z);
    }

    private static Vec3 readPoint(DataInput input, boolean materialize) throws IOException {
        double x = input.readDouble(), y = input.readDouble(), z = input.readDouble();
        if (!(Math.abs(x) <= 30_000_000 && Math.abs(y) <= 4096 && Math.abs(z) <= 30_000_000))
            throw new InvalidNavigationArtifactException("Invalid navigation point");
        return materialize ? new Vec3(x, y, z) : null;
    }

    private static void checkInterrupted(Runnable checkpoint) throws InterruptedIOException {
        checkpoint.run();
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Navigation decode interrupted");
    }

    private static final class InflatedInput extends FilterInputStream {
        private final long limit;
        private long consumed;
        private final Runnable checkpoint;

        InflatedInput(NavigationBytes encoded, long limit, Runnable checkpoint) throws IOException {
            super(new GZIPInputStream(encoded.payload()));
            this.checkpoint = checkpoint;
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            checkInterrupted(checkpoint);
            int value = in.read();
            if (value != -1) consumed = addWithin(consumed, 1, limit, "inflated bytes");
            return value;
        }

        @Override
        public int read(byte[] target, int offset, int count) throws IOException {
            Objects.checkFromIndexSize(offset, count, target.length);
            if (count == 0) return 0;
            if (consumed == limit) return read();
            checkInterrupted(checkpoint);
            int read = in.read(target, offset, (int) Math.min(count, limit - consumed));
            if (read > 0) consumed += read;
            return read;
        }
    }

    private static final class EncodedOutput extends ByteArrayOutputStream {
        void appendChecksum() { writeBytes(NavigationBytes.digest(buf, count)); }
    }

    private static OutputStream limitedOutput(OutputStream output, long maximum) {
        return new FilterOutputStream(output) {
            long written;
            @Override public void write(int value) throws IOException {
                if (++written > maximum) throw new IOException("Navigation artifact exceeds size limit"); out.write(value);
            }
            @Override public void write(byte[] bytes, int offset, int count) throws IOException {
                written += count;
                if (written > maximum) throw new IOException("Navigation artifact exceeds size limit"); out.write(bytes, offset, count);
            }
        };
    }
}
