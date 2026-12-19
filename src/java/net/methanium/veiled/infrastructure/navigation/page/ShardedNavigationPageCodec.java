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
import java.nio.ByteBuffer;
import java.util.ArrayList;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;

final class ShardedNavigationPageCodec {
    static final int KEY_BYTES = NavigationFormat.PHYSICAL_KEY_BYTES;
    static final int MIN_BYTES = NavigationFormat.MIN_PHYSICAL_PAGE_BYTES;
    static final int MAX_BYTES = NavigationFormat.MAX_PHYSICAL_PAGE_BYTES;

    private ShardedNavigationPageCodec() {}

    static void writeKey(ByteBuffer out, ShardedNavigationPage.Key key) {
        key.requirePhysical();
        out.putLong(key.coordinate().value()).putLong(key.shard()).putInt(key.localNode())
            .put((byte) key.kind().code()).putLong(key.firstOrdinal());
    }

    static ShardedNavigationPage.Key readKey(ByteBuffer in) {
        var key = new ShardedNavigationPage.Key(new NavigationPageId(in.getLong()), in.getLong(), in.getInt(),
            ShardedNavigationPage.Kind.fromCode(in.get()), in.getLong());
        key.requirePhysical();
        return key;
    }

    static byte[] encode(ShardedNavigationPage page, Runnable checkpoint) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            var key = ByteBuffer.allocate(KEY_BYTES);
            writeKey(key, page.key());
            out.write(key.array());
            out.writeInt(page.size());
            switch (page) {
                case ShardedNavigationPage.Nodes nodes -> {
                    for (var entry : nodes.entries()) {
                        checkpoint.run();
                        out.writeByte(entry.geometry().kind().id());
                        NavigationPageCodec.writePoint(out, entry.geometry().position());
                        out.writeLong(entry.outgoing());
                        out.writeLong(entry.incoming());
                    }
                }
                case ShardedNavigationPage.Outgoing outgoing -> {
                    for (var arc : outgoing.entries()) {
                        checkpoint.run();
                        writeRef(out, arc.target());
                        NavigationPageCodec.writeArcGeometry(out, arc, true);
                    }
                }
                case ShardedNavigationPage.Incoming incoming -> {
                    for (var ref : incoming.entries()) {
                        checkpoint.run();
                        writeRef(out, ref);
                    }
                }
                case ShardedNavigationPage.Seeds seeds -> {
                    for (var seed : seeds.entries()) {
                        checkpoint.run();
                        out.writeLong(seed.ref().shard());
                        out.writeInt(seed.ref().localId());
                        NavigationPageCodec.writePoint(out, seed.position());
                    }
                }
            }
        }
        return buffer.toByteArray();
    }

    static ShardedNavigationPage decode(ShardedNavigationPage.Key expected, byte[] payload, Runnable checkpoint)
            throws IOException {
        if (payload.length < MIN_BYTES || payload.length > MAX_BYTES) throw invalid("Invalid encoded physical page size");
        try (var in = new DataInputStream(new ByteArrayInputStream(payload))) {
            var key = readKey(ByteBuffer.wrap(in.readNBytes(KEY_BYTES)));
            if (!key.equals(expected)) throw invalid("Physical page key differs from its directory");
            int count = in.readInt();
            int capacity = key.kind() == ShardedNavigationPage.Kind.NODES ? ShardedNavigationPage.NODES_PER_SHARD
                : ShardedNavigationPage.ADJACENCY_PER_PAGE;
            if (count <= 0 || count > capacity) throw invalid("Invalid decoded physical page size");

            var page = switch (key.kind()) {
                case NODES -> readNodes(key, count, in, checkpoint);
                case OUTGOING -> readOutgoing(key, count, in, checkpoint);
                case INCOMING -> readIncoming(key, count, in, checkpoint);
                case SEEDS -> readSeeds(key, count, in, checkpoint);
            };
            if (in.read() != -1) throw invalid("Unexpected bytes after a physical page");
            return page;
        } catch (EOFException | IllegalArgumentException failure) {
            throw new InvalidNavigationArtifactException("Invalid sharded physical page", failure);
        }
    }

    private static ShardedNavigationPage.Nodes readNodes(ShardedNavigationPage.Key key, int count, DataInputStream in,
            Runnable checkpoint) throws IOException {
        var nodes = new ArrayList<ShardedNavigationPage.Node>(count);
        for (int offset = 0; offset < count; offset++) {
            checkpoint.run();
            var kind = NavigationNodeKind.fromId(in.readUnsignedByte());
            var node = new NavigationNode(offset, NavigationPageCodec.readPoint(in), kind);
            nodes.add(new ShardedNavigationPage.Node(node, in.readLong(), in.readLong()));
        }
        return new ShardedNavigationPage.Nodes(key, nodes);
    }

    private static ShardedNavigationPage.Outgoing readOutgoing(ShardedNavigationPage.Key key, int count,
            DataInputStream in, Runnable checkpoint) throws IOException {
        var arcs = new ArrayList<NavigationPage.Arc>(count);
        for (int offset = 0; offset < count; offset++) {
            checkpoint.run();
            arcs.add(NavigationPageCodec.readArcGeometry(in, readRef(in), true));
        }
        return new ShardedNavigationPage.Outgoing(key, arcs);
    }

    private static ShardedNavigationPage.Incoming readIncoming(ShardedNavigationPage.Key key, int count,
            DataInputStream in, Runnable checkpoint) throws IOException {
        var refs = new ArrayList<NavigationNodeRef>(count);
        for (int offset = 0; offset < count; offset++) {
            checkpoint.run();
            refs.add(readRef(in));
        }
        return new ShardedNavigationPage.Incoming(key, refs);
    }

    private static ShardedNavigationPage.Seeds readSeeds(ShardedNavigationPage.Key key, int count, DataInputStream in,
            Runnable checkpoint) throws IOException {
        var seeds = new ArrayList<ShardedNavigationPage.Seed>(count);
        for (int offset = 0; offset < count; offset++) {
            checkpoint.run();
            var ref = new NavigationNodeRef(key.coordinate(), in.readLong(), in.readInt());
            seeds.add(new ShardedNavigationPage.Seed(ref, NavigationPageCodec.readPoint(in)));
        }
        return new ShardedNavigationPage.Seeds(key, seeds);
    }

    static void writeRef(DataOutput out, NavigationNodeRef ref) throws IOException {
        out.writeLong(ref.page().value());
        out.writeLong(ref.shard());
        out.writeInt(ref.localId());
    }

    static NavigationNodeRef readRef(DataInput in) throws IOException {
        return new NavigationNodeRef(new NavigationPageId(in.readLong()), in.readLong(), in.readInt());
    }

    private static InvalidNavigationArtifactException invalid(String reason) { return new InvalidNavigationArtifactException(reason); }
}
