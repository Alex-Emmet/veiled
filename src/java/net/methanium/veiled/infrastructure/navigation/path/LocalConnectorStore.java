package net.methanium.veiled.infrastructure.navigation.path;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.h2.mvstore.MVMap;

final class LocalConnectorStore implements AutoCloseable {
    private NavigationScratchIndex scratch;
    private MVMap<String, byte[]> labels, frontier, settled;
    private boolean failed, closed;
    private final int cacheMegabytes;

    LocalConnectorStore(int labels, int frontier) {
        if (labels < 1 || frontier < 1) throw new IllegalArgumentException("Invalid connector resident allowance");
        cacheMegabytes = (int) Math.max(1, Math.min(8, ((long) Math.min(labels, frontier) * 512 + 1_048_575) / 1_048_576));
    }

    private void ready() throws IOException {
        if (failed || closed) throw new IOException("Connector search storage is unavailable");
        if (scratch != null) return;
        try {
            scratch = new NavigationScratchIndex(Path.of(System.getProperty("java.io.tmpdir")), cacheMegabytes);
            labels = scratch.map("labels");
            frontier = scratch.map("frontier");
            settled = scratch.map("settled");
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    LocalConnectorSearch.Label get(NavigationNodeRef node) throws IOException {
        ready();
        try {
            var bytes = labels.get(key(node));
            if (bytes == null) return null;
            try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
                double cost = input.readDouble();
                var position = position(input);
                var previous = input.readBoolean() ? ref(input) : null;
                var traversal = TraversalType.values()[input.readUnsignedByte()];
                int count = input.readInt();
                if (count < 0 || count > net.methanium.veiled.infrastructure.navigation.search.NavigationRoute.MAX_WAYPOINTS)
                    throw new IOException("Invalid connector passage length");
                var points = new ArrayList<Vec3>(count);
                for (int i = 0; i < count; i++) points.add(position(input));
                int portalCount = input.readInt();
                if (portalCount < 0 || portalCount > 16) throw new IOException("Invalid connector portal count");
                var portals = new ArrayList<BlockPos>(portalCount);
                for (int i = 0; i < portalCount; i++) portals.add(BlockPos.of(input.readLong()));
                if (input.read() != -1) throw new IOException("Invalid connector label");
                return new LocalConnectorSearch.Label(cost, position, new LocalConnectorSearch.Parent(previous, points, portals, traversal));
            }
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    boolean settled(NavigationNodeRef node) throws IOException {
        ready();
        try { return settled.containsKey(key(node)); }
        catch (RuntimeException failure) { throw fail(failure); }
    }

    void settle(NavigationNodeRef node) throws IOException {
        ready();
        try {
            settled.put(key(node), new byte[0]);
            scratch.changed();
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    void offer(NavigationNodeRef node, LocalConnectorSearch.Label label) throws IOException {
        ready();
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeDouble(label.cost());
            position(output, label.position());
            var parent = label.parent();
            output.writeBoolean(parent.previous() != null);
            if (parent.previous() != null) ref(output, parent.previous());
            output.writeByte(parent.traversal().ordinal());
            output.writeInt(parent.passage().size());
            for (var point : parent.passage()) position(output, point);
            output.writeInt(parent.portals().size());
            for (var portal : parent.portals()) output.writeLong(portal.asLong());
        }
        var visit = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(visit)) {
            ref(output, node);
            output.writeDouble(label.cost());
        }
        try {
            frontier.put(priority(node, label.cost()), visit.toByteArray());
            labels.put(key(node), bytes.toByteArray());
            scratch.changed();
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    LocalConnectorSearch.Frontier peek() throws IOException {
        ready();
        try {
            return frontier.isEmpty() ? null : frontierEntry(frontier.firstKey());
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    List<LocalConnectorSearch.Frontier> leadingEntries(int limit) throws IOException {
        ready();
        try {
            var result = new ArrayList<LocalConnectorSearch.Frontier>(limit);
            var keys = frontier.keyIterator(null);
            while (result.size() < limit && keys.hasNext()) result.add(frontierEntry(keys.next()));
            return result;
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    private LocalConnectorSearch.Frontier frontierEntry(String key) throws IOException {
        try (var input = new DataInputStream(new ByteArrayInputStream(frontier.get(key)))) {
            return new LocalConnectorSearch.Frontier(ref(input), input.readDouble());
        }
    }

    void remove() throws IOException {
        ready();
        try {
            frontier.remove(frontier.firstKey());
            scratch.changed();
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    long retainedUnits() { return scratch == null ? 1 : scratch.retainedUnits(); }
    private IOException fail(RuntimeException failure) {
        failed = true;
        return new IOException("Connector scratch operation failed", failure);
    }
    private static String priority(NavigationNodeRef node, double cost) {
        return NavigationScratchIndex.orderedDouble(cost) + key(node);
    }
    private static String key(NavigationNodeRef node) {
        return NavigationScratchIndex.number(node.page().value() ^ Long.MIN_VALUE)
            + NavigationScratchIndex.number(node.shard()) + NavigationScratchIndex.number(node.localId());
    }
    private static void ref(DataOutputStream output, NavigationNodeRef node) throws IOException {
        output.writeLong(node.page().value());
        output.writeLong(node.shard());
        output.writeInt(node.localId());
    }
    private static NavigationNodeRef ref(DataInputStream input) throws IOException {
        return new NavigationNodeRef(new NavigationPageId(input.readLong()), input.readLong(), input.readInt());
    }
    private static void position(DataOutputStream output, Vec3 point) throws IOException {
        output.writeDouble(point.x);
        output.writeDouble(point.y);
        output.writeDouble(point.z);
    }
    private static Vec3 position(DataInputStream input) throws IOException {
        return new Vec3(input.readDouble(), input.readDouble(), input.readDouble());
    }
    @Override public void close() throws IOException {
        if (!closed && scratch != null) scratch.close();
        closed = true;
    }
}
