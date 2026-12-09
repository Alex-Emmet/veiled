package net.methanium.veiled.infrastructure.navigation.path;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.TreeSet;
import java.util.function.ToDoubleFunction;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.h2.mvstore.MVMap;

final class LocalConnectorStore implements AutoCloseable {
    // Estimated heap bytes for a resident label, each of its passage points or portals, a settled node and a queued visit.
    static final long LABEL_BYTES = 240, POINT_BYTES = 48, SETTLED_BYTES = 48, VISIT_BYTES = 80;
    static final long MAX_RESIDENT_BYTES = 4L << 20;

    // Matches the scratch key order so spilling does not change which visit is expanded next.
    private static final Comparator<LocalConnectorSearch.Frontier> ORDER = Comparator
        .comparingDouble(LocalConnectorSearch.Frontier::priority)
        .thenComparing((LocalConnectorSearch.Frontier entry) -> entry.node().page().value(), Long::compare)
        .thenComparing(entry -> entry.node().shard(), Long::compareUnsigned)
        .thenComparing(entry -> (long) entry.node().localId(), Long::compareUnsigned);

    private final HashMap<NavigationNodeRef, LocalConnectorSearch.Label> residentLabels = new HashMap<>();
    private final HashSet<NavigationNodeRef> residentSettled = new HashSet<>();
    private final TreeSet<LocalConnectorSearch.Frontier> residentFrontier = new TreeSet<>(ORDER);
    private final long allowance;
    private long residentBytes;

    private NavigationScratchIndex scratch;
    private MVMap<String, byte[]> labels, frontier, settled;
    private boolean failed, closed;
    private final int cacheMegabytes;

    LocalConnectorStore(int labels, int frontier) {
        this(labels, frontier, Math.min(MAX_RESIDENT_BYTES, labels * (LABEL_BYTES + SETTLED_BYTES) + frontier * VISIT_BYTES));
    }

    LocalConnectorStore(int labels, int frontier, long allowance) {
        if (labels < 1 || frontier < 1 || allowance < 0) throw new IllegalArgumentException("Invalid connector resident allowance");
        cacheMegabytes = (int) Math.max(1, Math.min(8, ((long) Math.min(labels, frontier) * 512 + 1_048_575) / 1_048_576));
        this.allowance = allowance;
    }

    private void available() throws IOException {
        if (failed || closed) throw new IOException("Connector search storage is unavailable");
    }

    private void admit(long bytes) throws IOException {
        residentBytes += bytes;
        if (scratch != null || residentBytes <= allowance) return;
        try {
            scratch = new NavigationScratchIndex(Path.of(System.getProperty("java.io.tmpdir")), cacheMegabytes);
            labels = scratch.map("labels");
            frontier = scratch.map("frontier");
            settled = scratch.map("settled");
            for (var entry : residentLabels.entrySet()) labels.put(key(entry.getKey()), encode(entry.getValue()));
            for (var node : residentSettled) settled.put(key(node), new byte[0]);
            for (var entry : residentFrontier) frontier.put(priority(entry), encode(entry));
            scratch.flush();
        } catch (IOException failure) {
            failed = true;
            throw failure;
        } catch (RuntimeException failure) { throw fail(failure); }
        residentLabels.clear();
        residentSettled.clear();
        residentFrontier.clear();
        residentBytes = 0;
    }

    boolean spilled() { return scratch != null; }

    LocalConnectorSearch.Label get(NavigationNodeRef node) throws IOException {
        available();
        if (scratch == null) return residentLabels.get(node);
        try {
            var bytes = labels.get(key(node));
            if (bytes == null) return null;
            try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
                double cost = input.readDouble();
                var position = position(input);
                var previous = input.readBoolean() ? ref(input) : null;
                var traversal = TraversalType.values()[input.readUnsignedByte()];
                int count = input.readInt();
                if (count < 0 || count > net.methanium.veiled.spatial.navigation.NavigationRoute.MAX_WAYPOINTS)
                    throw new IOException("Invalid connector passage length");
                var points = new ArrayList<Vec3>(count);
                for (int i = 0; i < count; i++) points.add(position(input));
                int portalCount = input.readInt();
                if (portalCount < 0 || portalCount != input.available() / Long.BYTES)
                    throw new IOException("Invalid connector portal count");
                var portals = new ArrayList<BlockPos>(portalCount);
                for (int i = 0; i < portalCount; i++) portals.add(BlockPos.of(input.readLong()));
                if (input.read() != -1) throw new IOException("Invalid connector label");
                return new LocalConnectorSearch.Label(cost, position, new LocalConnectorSearch.Parent(previous, points, portals, traversal));
            }
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    boolean settled(NavigationNodeRef node) throws IOException {
        available();
        if (scratch == null) return residentSettled.contains(node);
        try { return settled.containsKey(key(node)); }
        catch (RuntimeException failure) { throw fail(failure); }
    }

    void settle(NavigationNodeRef node) throws IOException {
        available();
        if (scratch == null) {
            if (residentSettled.add(node)) admit(SETTLED_BYTES);
            return;
        }
        try {
            settled.put(key(node), new byte[0]);
            scratch.changed();
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    void offer(NavigationNodeRef node, LocalConnectorSearch.Label label, double priority) throws IOException {
        available();
        var visit = new LocalConnectorSearch.Frontier(node, label.cost(), priority);
        if (scratch == null) {
            var previous = residentLabels.put(node, label);
            long bytes = bytes(label) - (previous == null ? 0 : bytes(previous));
            // Like the scratch map, an equal key replaces the earlier visit.
            if (residentFrontier.add(visit)) bytes += VISIT_BYTES;
            else {
                residentFrontier.remove(visit);
                residentFrontier.add(visit);
            }
            admit(bytes);
            return;
        }
        var bytes = encode(label);
        try {
            frontier.put(priority(visit), encode(visit));
            labels.put(key(node), bytes);
            scratch.changed();
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    // Re-keys live visits after the candidate set changes and drops superseded or settled visits.
    void reprioritize(ToDoubleFunction<Vec3> bound) throws IOException {
        available();
        if (scratch == null) {
            var live = new ArrayList<LocalConnectorSearch.Frontier>(residentFrontier.size());
            for (var entry : residentFrontier) {
                var label = residentLabels.get(entry.node());
                if (residentSettled.contains(entry.node()) || label.cost() != entry.cost()) continue;
                live.add(new LocalConnectorSearch.Frontier(entry.node(), entry.cost(), entry.cost() + bound.applyAsDouble(label.position())));
            }
            residentBytes -= (long) (residentFrontier.size() - live.size()) * VISIT_BYTES;
            residentFrontier.clear();
            residentFrontier.addAll(live);
            return;
        }
        try {
            var next = scratch.map(frontier.getName().equals("frontier") ? "frontier-rekey" : "frontier");
            for (var key : frontier.keySet()) {
                var entry = frontierEntry(frontier.get(key));
                if (settled(entry.node())) continue;
                var label = get(entry.node());
                if (label.cost() != entry.cost()) continue;
                var visit = new LocalConnectorSearch.Frontier(entry.node(), entry.cost(), entry.cost() + bound.applyAsDouble(label.position()));
                next.put(priority(visit), encode(visit));
                scratch.changed();
            }
            scratch.clear(frontier);
            frontier = next;
        } catch (IOException failure) {
            failed = true;
            throw failure;
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    LocalConnectorSearch.Frontier peek() throws IOException {
        available();
        if (scratch == null) return residentFrontier.isEmpty() ? null : residentFrontier.first();
        try {
            return frontier.isEmpty() ? null : frontierEntry(frontier.get(frontier.firstKey()));
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    List<LocalConnectorSearch.Frontier> leadingEntries(int limit) throws IOException {
        available();
        if (scratch == null) return residentFrontier.stream().limit(limit).toList();
        try {
            var result = new ArrayList<LocalConnectorSearch.Frontier>(limit);
            var keys = frontier.keyIterator(null);
            while (result.size() < limit && keys.hasNext()) result.add(frontierEntry(frontier.get(keys.next())));
            return result;
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    void remove() throws IOException {
        available();
        if (scratch == null) {
            if (residentFrontier.pollFirst() != null) residentBytes -= VISIT_BYTES;
            return;
        }
        try {
            frontier.remove(frontier.firstKey());
            scratch.changed();
        } catch (RuntimeException failure) { throw fail(failure); }
    }

    long retainedUnits() { return scratch == null ? 1 + (residentBytes + 7) / 8 : scratch.retainedUnits(); }

    private IOException fail(RuntimeException failure) {
        failed = true;
        return new IOException("Connector scratch operation failed", failure);
    }

    private static long bytes(LocalConnectorSearch.Label label) {
        return LABEL_BYTES + POINT_BYTES * (label.parent().passage().size() + label.parent().portals().size());
    }

    private static byte[] encode(LocalConnectorSearch.Label label) throws IOException {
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
        return bytes.toByteArray();
    }

    private static byte[] encode(LocalConnectorSearch.Frontier visit) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            ref(output, visit.node());
            output.writeDouble(visit.cost());
            output.writeDouble(visit.priority());
        }
        return bytes.toByteArray();
    }

    private static LocalConnectorSearch.Frontier frontierEntry(byte[] bytes) throws IOException {
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            return new LocalConnectorSearch.Frontier(ref(input), input.readDouble(), input.readDouble());
        }
    }

    private static String priority(LocalConnectorSearch.Frontier visit) {
        return NavigationScratchIndex.orderedDouble(visit.priority()) + key(visit.node());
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
        residentLabels.clear();
        residentSettled.clear();
        residentFrontier.clear();
        closed = true;
    }
}
