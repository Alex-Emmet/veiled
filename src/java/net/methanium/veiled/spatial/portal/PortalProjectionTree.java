package net.methanium.veiled.spatial.portal;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Bounds;
import net.methanium.veiled.spatial.portal.PortalProjectionPage.Kind;

public final class PortalProjectionTree {
    private record Tree(Map<Long, byte[]> payloads, List<Map<Long, byte[]>> levels, List<byte[]> empty) {}
    private final Bounds coverage;
    private final Map<Kind, Tree> trees;

    private PortalProjectionTree(Bounds coverage, Map<Kind, Tree> trees) {
        this.coverage = coverage;
        this.trees = Map.copyOf(trees);
    }

    public static PortalProjectionTree build(PortalInteractionSnapshotPayload snapshot) throws IOException {
        return build(PortalProjectionSnapshot.capture(snapshot));
    }

    public static PortalProjectionTree build(PortalProjectionSnapshot snapshot) throws IOException {
        return build(snapshot, () -> false);
    }

    public static PortalProjectionTree build(PortalProjectionSnapshot snapshot, java.util.function.BooleanSupplier cancelled) throws IOException {
        var grouped = new HashMap<Address, List<PortalInteractionRule>>();
        for (var door : snapshot.doors()) {
            check(cancelled);
            grouped.computeIfAbsent(Address.containing(door.lowerPosition()), ignored -> new ArrayList<>()).add(door);
        }
        var addresses = List.copyOf(grouped.keySet());
        int minX = 0, minY = 0, minZ = 0, maxX = 0, maxY = 0, maxZ = 0;
        if (!addresses.isEmpty()) {
            minX = maxX = addresses.getFirst().x();
            minY = maxY = addresses.getFirst().y();
            minZ = maxZ = addresses.getFirst().z();
            for (var address : addresses) {
                minX = Math.min(minX, address.x()); maxX = Math.max(maxX, address.x());
                minY = Math.min(minY, address.y()); maxY = Math.max(maxY, address.y());
                minZ = Math.min(minZ, address.z()); maxZ = Math.max(maxZ, address.z());
            }
        }
        var coverage = snapshot.coverage() == null
            ? new Bounds(new Address(minX, minY, minZ), new Address(maxX, maxY, maxZ)) : snapshot.coverage();
        var trees = new java.util.EnumMap<Kind, Tree>(Kind.class);
        for (var kind : Kind.values()) {
            var payloads = new HashMap<Long, byte[]>();
            var leaves = new HashMap<Long, byte[]>();
            byte[] emptyBytes = PortalProjectionPage.encode(kind, List.of());
            var empty = new ArrayList<byte[]>();
            empty.add(PortalProjectionPage.leaf(kind, coverage.minimum(), 0, emptyBytes));
            for (var address : addresses) {
                check(cancelled);
                long index = coverage.index(address);
                byte[] payload = PortalProjectionRows.encode(grouped.get(address), kind);
                if (payload.length == Integer.BYTES) continue;
                payloads.put(index, payload);
                leaves.put(index, PortalProjectionPage.leaf(kind, address, index, payload));
            }
            var levels = new ArrayList<Map<Long, byte[]>>();
            levels.add(Map.copyOf(leaves));
            long pages = coverage.pages();
            int height = pages == 1 ? 0 : Long.SIZE - Long.numberOfLeadingZeros(pages - 1);
            for (int level = 0; level < height; level++) {
                byte[] absent = empty.get(level);
                var parents = new HashMap<Long, byte[]>();
                for (long index : leaves.keySet()) {
                    check(cancelled);
                    long parent = index >>> 1;
                    parents.computeIfAbsent(parent, ignored -> PackageHashes.merkleBranch(
                        levels.getLast().getOrDefault(parent << 1, absent), levels.getLast().getOrDefault((parent << 1) | 1, absent)));
                }
                empty.add(PackageHashes.merkleBranch(absent, absent));
                leaves = parents;
                levels.add(Map.copyOf(leaves));
            }
            trees.put(kind, new Tree(Map.copyOf(payloads), List.copyOf(levels), List.copyOf(empty)));
        }
        return new PortalProjectionTree(coverage, trees);
    }

    private static void check(java.util.function.BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
    }

    public Bounds coverage() { return coverage; }

    public String root(Kind kind) {
        var tree = trees.get(kind);
        return HexFormat.of().formatHex(tree.levels().getLast().getOrDefault(0L, tree.empty().getLast()));
    }

    public PortalProjectionPage page(PortalProjectionKey key, Address address, Kind kind) throws IOException {
        long index = coverage.index(address);
        var tree = trees.get(kind);
        byte[] bytes = tree.payloads().getOrDefault(index, PortalProjectionPage.encode(kind, List.of()));
        var proof = new ArrayList<String>();
        long cursor = index;
        for (int level = 0; level + 1 < tree.levels().size(); level++) {
            proof.add(HexFormat.of().formatHex(tree.levels().get(level).getOrDefault(cursor ^ 1, tree.empty().get(level))));
            cursor >>>= 1;
        }
        return new PortalProjectionPage(key, address, kind, bytes, proof);
    }
}
