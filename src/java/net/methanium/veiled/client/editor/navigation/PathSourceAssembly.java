package net.methanium.veiled.client.editor.navigation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDestinationBinding;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.network.codec.cartography.PathSourceRows;
import net.methanium.veiled.network.payload.cartography.PathSourceProtocol;
import net.methanium.veiled.network.view.cartography.PathSourceRef;

final class PathSourceAssembly {
    private static final int MAX_STAGED_BYTES = 8 * 1024 * 1024;

    static final class BudgetExceeded extends RuntimeException {}

    private final PathSourceRef target;
    private final java.security.MessageDigest digest = PackageHashes.sha256Digest();
    private final HashMap<UUID, PathPoint> points = new HashMap<>();
    private final HashMap<UUID, PathLink> links = new HashMap<>();
    private final HashMap<DestinationKey, HashSet<UUID>> bindings = new HashMap<>();
    private final boolean delta;
    private PathSourceRows.Row lastRow;
    private int stagedBytes;
    private int approvals;

    PathSourceAssembly(PathSourceRef target, PathNetworkDefinition base) {
        this.target = target;
        delta = base != null;
        if (target.points() > MAX_STAGED_BYTES / 41 || target.links() > MAX_STAGED_BYTES / 50
                || target.bindings() > MAX_STAGED_BYTES / 49) throw new BudgetExceeded();

        if (base == null) return;
        for (var point : base.points()) points.put(point.id(), point);
        for (var link : base.links()) links.put(link.id(), link);
        for (var binding : base.destinationBindings()) {
            bindings.put(binding.destination(), new HashSet<>(binding.pointIds()));
            approvals += binding.pointIds().size();
        }
        validateBudget();
    }

    PathNetworkDefinition accept(PathSourceProtocol.Page page) {
        byte[] body = page.bytes();
        stagedBytes += body.length;
        if (stagedBytes > MAX_STAGED_BYTES) throw new BudgetExceeded();
        for (var change : PathSourceRows.decode(body)) {
            var row = change.row();
            if (lastRow != null && PathSourceRows.compare(lastRow, row) >= 0 || change.remove() && !delta)
                throw new IllegalArgumentException("Path source rows are out of order");
            lastRow = row;
            apply(change);
        }
        validateBudget();

        digest.update(body);
        if (page.completionDigest().isEmpty()) return null;
        if (!page.completionDigest().equals(HexFormat.of().formatHex(digest.digest())))
            throw new IllegalArgumentException("Path source digest mismatch");

        var result = new PathNetworkDefinition(List.copyOf(points.values()), List.copyOf(links.values()),
            bindings.entrySet().stream().map(entry -> new PathDestinationBinding(entry.getKey(), List.copyOf(entry.getValue()))).toList());
        if (!target.matches(result)) throw new IllegalArgumentException("Incomplete path source");
        return result;
    }

    private void validateBudget() {
        long residentBytes = 41L * points.size() + 50L * links.size() + 49L * approvals;
        if (residentBytes > MAX_STAGED_BYTES) throw new BudgetExceeded();
    }

    private void apply(PathSourceRows.Change change) {
        switch (change.row()) {
            case PathSourceRows.Point row -> {
                var point = row.point();
                if (!change.remove()) points.put(point.id(), point);
                else if (!points.remove(point.id(), point)) throw new IllegalArgumentException("Missing source point");
            }
            case PathSourceRows.Link row -> {
                var link = row.link();
                if (!change.remove()) links.put(link.id(), link);
                else if (!links.remove(link.id(), link)) throw new IllegalArgumentException("Missing source link");
            }
            case PathSourceRows.Approval approval -> {
                if (change.remove()) {
                    var current = bindings.get(approval.destination());
                    if (current == null || !current.remove(approval.point())) throw new IllegalArgumentException("Missing exit approval");
                    if (current.isEmpty()) bindings.remove(approval.destination());
                    approvals--;
                } else {
                    var current = bindings.computeIfAbsent(approval.destination(), unused -> new HashSet<>());
                    if (!current.add(approval.point())) throw new IllegalArgumentException("Duplicate exit approval");
                    approvals++;
                }
            }
        }
    }
}
