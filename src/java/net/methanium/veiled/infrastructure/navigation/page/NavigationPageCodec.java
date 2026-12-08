package net.methanium.veiled.infrastructure.navigation.page;

import net.methanium.veiled.spatial.navigation.format.NavigationFormat;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.page.LinearMotion;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class NavigationPageCodec {
    static final int MAX_BYTES = NavigationFormat.MAX_PAGE_BYTES;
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
                    writeHistoricalRef(writer, arc.target());
                    writeArcGeometry(writer, arc, false);
                }
                writer.writeInt(node.incoming().size());
                for (var predecessor : node.incoming()) writeHistoricalRef(writer, predecessor);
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
                    arcs.add(readArcGeometry(reader, readRef(reader), false));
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

    static void writeArcGeometry(DataOutput writer, NavigationPage.Arc arc, boolean stagedMotion) throws IOException {
        var motion = stagedMotion ? arc.motion() : null;
        writer.writeByte(arc.traversal().id());
        writer.writeDouble(arc.cost());
        writer.writeByte(arc.passage().size() | (motion == null ? 0 : 0x80));
        for (var point : arc.passage()) writePoint(writer, point);
        writer.writeByte(arc.portals().size());
        for (var portal : arc.portals()) {
            writer.writeInt(portal.getX());
            writer.writeInt(portal.getY());
            writer.writeInt(portal.getZ());
        }
        if (motion != null) {
            writer.writeByte(switch (motion.profile()) {
                case V5 -> 5;
                case V6 -> 6;
            });
            writer.writeByte(motion.ends().size());
            for (var point : motion.ends()) writePoint(writer, point);
        }
    }

    static NavigationPage.Arc readArcGeometry(DataInput reader, NavigationNodeRef target, boolean stagedMotion) throws IOException {
        var traversal = TraversalType.fromId(reader.readUnsignedByte());
        double cost = reader.readDouble();
        int header = reader.readUnsignedByte();
        int points = stagedMotion ? header & 0x7f : header;
        if (points == 0 || points > 4) throw new InvalidNavigationArtifactException("Invalid navigation page passage length");

        var passage = new ArrayList<Vec3>(points);
        for (int index = 0; index < points; index++) passage.add(readPoint(reader));
        int portalCount = reader.readUnsignedByte();
        if (portalCount > 16) throw new InvalidNavigationArtifactException("Invalid navigation page portal count");

        var portals = new ArrayList<BlockPos>(portalCount);
        for (int index = 0; index < portalCount; index++)
            portals.add(new BlockPos(reader.readInt(), reader.readInt(), reader.readInt()));
        LinearMotion motion = null;
        if ((header & 0x80) != 0) {
            var profile = switch (reader.readUnsignedByte()) {
                case 5 -> NavigationMovementProfile.V5;
                case 6 -> NavigationMovementProfile.V6;
                default -> throw new InvalidNavigationArtifactException("Unknown linear movement profile");
            };
            int count = reader.readUnsignedByte();
            if (count < 1 || count > LinearMotion.MAX_ENDS)
                throw new InvalidNavigationArtifactException("Invalid linear movement certificate length");

            var ends = new ArrayList<Vec3>(count);
            for (int index = 0; index < count; index++) ends.add(readPoint(reader));
            motion = new LinearMotion(profile, ends);
        }
        return new NavigationPage.Arc(target, traversal, cost, passage, portals, motion);
    }

    static void writePoint(DataOutput writer, Vec3 point) throws IOException {
        writer.writeDouble(point.x);
        writer.writeDouble(point.y);
        writer.writeDouble(point.z);
    }

    static Vec3 readPoint(DataInput reader) throws IOException {
        return new Vec3(reader.readDouble(), reader.readDouble(), reader.readDouble());
    }

    static void writeHistoricalRef(DataOutputStream writer, NavigationNodeRef ref) throws IOException {
        if (ref.shard() != 0)
            throw new InvalidNavigationArtifactException("Historical navigation cannot encode a sharded node reference");
        writer.writeLong(ref.page().value());
        writer.writeInt(ref.localId());
    }

    private static NavigationNodeRef readRef(DataInputStream reader) throws IOException {
        return new NavigationNodeRef(new NavigationPageId(reader.readLong()), reader.readInt());
    }

}
