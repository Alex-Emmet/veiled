package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.io.*;
import java.util.*;
import java.util.zip.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class NavigationArtifactCodec {
    public static final int FORMAT_VERSION = 3;
    public static final int MAX_BYTES = 64 * 1024 * 1024;
    private static final long MAX_DECODED_BYTES = 512L * 1024 * 1024;
    private NavigationArtifactCodec() {}
    public static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    public static byte[] encode(NavigationGraph graph) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(limitedOutput(new GZIPOutputStream(limitedOutput(bytes, MAX_BYTES - 32)), MAX_DECODED_BYTES))) {
            output.writeInt(0x564e4731); output.writeInt(FORMAT_VERSION); output.writeLong(graph.revision()); output.writeUTF(graph.movementProfile());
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
        byte[] payload = bytes.toByteArray();
        bytes.write(HexFormat.of().parseHex(hash(payload)));
        return bytes.toByteArray();
    }
    public static NavigationGraph decode(byte[] bytes) throws IOException {
        if (bytes.length < 33 || bytes.length > MAX_BYTES) throw new IOException("Invalid navigation artifact length");
        int length = bytes.length - 32;
        byte[] payload = Arrays.copyOf(bytes, length);
        if (!java.security.MessageDigest.isEqual(HexFormat.of().parseHex(hash(payload)), Arrays.copyOfRange(bytes, length, bytes.length)))
            throw new IOException("Navigation checksum mismatch");
        try (var input = new DataInputStream(new FilterInputStream(new GZIPInputStream(new ByteArrayInputStream(payload))) {
            long remaining = MAX_DECODED_BYTES;
            @Override public int read() throws IOException {
                int value = in.read();
                if (value != -1 && remaining-- <= 0) throw new IOException("Navigation decode limit");
                return value;
            }
            @Override public int read(byte[] target, int offset, int count) throws IOException {
                java.util.Objects.checkFromIndexSize(offset, count, target.length);
                if (count == 0) return 0;
                if (remaining == 0) {
                    if (in.read() != -1) throw new IOException("Navigation decode limit");
                    return -1;
                }
                int read = in.read(target, offset, (int) Math.min(count, remaining));
                if (read > 0) remaining -= read;
                return read;
            }
        })) {
            if (input.readInt() != 0x564e4731 || input.readInt() != FORMAT_VERSION) throw new IOException("Unsupported navigation format");
            long revision = input.readLong(); String profile = input.readUTF();
            int portalCount = count(input.readInt(), 65536);
            var portals = new ArrayList<BlockPos>();
            for (int i = 0; i < portalCount; i++) portals.add(BlockPos.of(input.readLong()));
            int nodeCount = count(input.readInt(), NavigationGraphValidator.MAX_NODES);
            var nodes = new ArrayList<NavigationNode>();
            for (int i = 0; i < nodeCount; i++) {
                var kind = NavigationNodeKind.fromId(input.readUnsignedByte());
                nodes.add(new NavigationNode(i, readPoint(input), kind));
            }
            var adjacency = new ArrayList<List<NavigationEdge>>();
            int edgesLeft = NavigationGraphValidator.MAX_EDGES;
            for (int i = 0; i < nodeCount; i++) {
                int edgeCount = count(input.readInt(), Math.min(256, edgesLeft)); edgesLeft -= edgeCount;
                var edges = new ArrayList<NavigationEdge>();
                for (int j = 0; j < edgeCount; j++) {
                    int to = input.readInt();
                    var traversal = TraversalType.fromId(input.readUnsignedByte());
                    double cost = input.readDouble();
                    int points = count(input.readUnsignedByte(), 4);
                    var passage = new ArrayList<Vec3>();
                    for (int p = 0; p < points; p++) passage.add(readPoint(input));
                    int required = count(input.readUnsignedByte(), 16);
                    var access = new ArrayList<Integer>();
                    for (int p = 0; p < required; p++) access.add(input.readInt());
                    edges.add(new NavigationEdge(i, to, traversal, cost, passage, access));
                }
                adjacency.add(List.copyOf(edges));
            }
            if (input.read() != -1) throw new IOException("Trailing navigation data");
            return new NavigationGraph(revision, profile, nodes, adjacency, portals);
        } catch (IllegalArgumentException failure) { throw new IOException("Invalid navigation graph", failure); }
    }
    private static int count(int count, int maximum) throws IOException {
        if (count < 0 || count > maximum) throw new IOException("Invalid navigation count");
        return count;
    }
    private static void writePoint(DataOutput output, Vec3 point) throws IOException {
        output.writeDouble(point.x); output.writeDouble(point.y); output.writeDouble(point.z);
    }
    private static Vec3 readPoint(DataInput input) throws IOException { return new Vec3(input.readDouble(), input.readDouble(), input.readDouble()); }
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
