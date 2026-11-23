package net.methanium.veiled.infrastructure.navigation.page;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class NavigationPageCodec {
    static final int MAX_BYTES = 24 << 20;
    private NavigationPageCodec() {}

    static byte[] encode(NavigationPage page, Runnable checkpoint) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var writer = new DataOutputStream(buffer)) {
            writer.writeLong(page.id().value());
            writer.writeInt(page.nodes().size());
            for (var node : page.nodes()) {
                checkpoint.run();
                writer.writeByte(node.geometry().kind().id());
                writePoint(writer, node.geometry().position());
                writer.writeShort(node.outgoing().size());
                for (var arc : node.outgoing()) {
                    writeRef(writer, arc.target());
                    writer.writeByte(arc.traversal().id());
                    writer.writeDouble(arc.cost());
                    writer.writeByte(arc.passage().size());
                    for (var point : arc.passage()) writePoint(writer, point);
                    writer.writeByte(arc.portals().size());
                    for (var portal : arc.portals()) {
                        writer.writeInt(portal.getX());
                        writer.writeInt(portal.getY());
                        writer.writeInt(portal.getZ());
                    }
                }
                writer.writeInt(node.incoming().size());
                for (var predecessor : node.incoming()) writeRef(writer, predecessor);
            }
        }
        if (buffer.size() > MAX_BYTES) throw new InvalidNavigationArtifactException("Navigation page exceeds its encoding limit");
        return buffer.toByteArray();
    }

    static NavigationPage decode(byte[] encoded, NavigationPageDirectory.Descriptor descriptor, Runnable checkpoint) throws IOException {
        checkpoint.run();
        if (encoded.length != descriptor.encodedBytes() || !NavigationBytes.contentHash(encoded, checkpoint).equals(descriptor.hash()))
            throw new InvalidNavigationArtifactException("Navigation page content differs from its directory");
        try (var reader = new DataInputStream(new ByteArrayInputStream(encoded))) {
            var id = new NavigationPageId(reader.readLong());
            int nodeCount = reader.readInt();
            if (!descriptor.id().equals(id) || nodeCount != descriptor.nodes())
                throw new InvalidNavigationArtifactException("Navigation page header differs from its directory");

            var nodes = new ArrayList<NavigationPage.Node>(nodeCount);
            int edgeCount = 0, predecessorCount = 0;
            for (int i = 0; i < nodeCount; i++) {
                checkpoint.run();
                var kind = NavigationNodeKind.fromId(reader.readUnsignedByte());
                var point = readPoint(reader);
                int edges = reader.readUnsignedShort();
                if (edges > NavigationPage.MAX_OUTGOING_PER_NODE || (edgeCount += edges) > descriptor.edges())
                    throw new InvalidNavigationArtifactException("Invalid paged navigation edge count");

                var arcs = new ArrayList<NavigationPage.Arc>(edges);
                for (int j = 0; j < edges; j++) {
                    var ref = readRef(reader);
                    var traversal = TraversalType.fromId(reader.readUnsignedByte());
                    double cost = reader.readDouble();
                    int points = reader.readUnsignedByte();
                    if (points == 0 || points > 4) throw new InvalidNavigationArtifactException("Invalid navigation page passage length");

                    var passage = new ArrayList<Vec3>(points);
                    for (int p = 0; p < points; p++) passage.add(readPoint(reader));
                    int portalCount = reader.readUnsignedByte();
                    if (portalCount > 16) throw new InvalidNavigationArtifactException("Invalid navigation page portal count");

                    var portals = new ArrayList<BlockPos>(portalCount);
                    for (int p = 0; p < portalCount; p++) portals.add(new BlockPos(reader.readInt(), reader.readInt(), reader.readInt()));
                    arcs.add(new NavigationPage.Arc(ref, traversal, cost, passage, portals));
                }

                int incoming = reader.readInt();
                if (incoming < 0 || incoming > NavigationPage.MAX_INCOMING - predecessorCount || incoming > reader.available() / 12)
                    throw new InvalidNavigationArtifactException("Invalid navigation page predecessor count");
                predecessorCount += incoming;
                var predecessors = new ArrayList<NavigationNodeRef>(incoming);
                for (int j = 0; j < incoming; j++) {
                    if ((j & 255) == 0) checkpoint.run();
                    predecessors.add(readRef(reader));
                }
                nodes.add(new NavigationPage.Node(new NavigationNode(i, point, kind), arcs, predecessors));
            }
            if (reader.read() != -1 || edgeCount != descriptor.edges())
                throw new InvalidNavigationArtifactException("Navigation page length or edge count differs from its directory");
            return new NavigationPage(id, nodes);
        } catch (EOFException | IllegalArgumentException | IndexOutOfBoundsException failure) {
            throw new InvalidNavigationArtifactException("Invalid navigation page", failure);
        }
    }

    private static void writePoint(DataOutputStream writer, Vec3 point) throws IOException {
        writer.writeDouble(point.x);
        writer.writeDouble(point.y);
        writer.writeDouble(point.z);
    }

    private static Vec3 readPoint(DataInputStream reader) throws IOException {
        return new Vec3(reader.readDouble(), reader.readDouble(), reader.readDouble());
    }

    private static void writeRef(DataOutputStream writer, NavigationNodeRef ref) throws IOException {
        writer.writeLong(ref.page().value());
        writer.writeInt(ref.localId());
    }

    private static NavigationNodeRef readRef(DataInputStream reader) throws IOException {
        return new NavigationNodeRef(new NavigationPageId(reader.readLong()), reader.readInt());
    }

}
