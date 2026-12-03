package net.methanium.veiled.client.editor.navigation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.map.persistence.AuthoredNavigation.EntryRegion;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Position;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Section;
import net.methanium.veiled.map.persistence.PathSourceRepository.Cell;
import net.methanium.veiled.network.payload.cartography.AuthoredPathWindowProtocol.Page;
import net.methanium.veiled.network.payload.cartography.AuthoredPathWindowProtocol.Query;
import net.methanium.veiled.network.payload.cartography.AuthoredPathWindowProtocol.Request;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Status;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class ClientAuthoredPathWindow {
    private static final int PAGES_PER_QUERY = 2;
    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(2);

    record Bounds(Query query, AABB box) {}
    private record Scan(Request request, int page) {}

    private static final class CellScan {
        private final ArrayDeque<Scan> queued = new ArrayDeque<>();
        private final List<Bounds> bounds = new ArrayList<>();
    }

    private final UUID session;
    private final long revision;
    private final LinkedHashMap<Cell, CellScan> cells = new LinkedHashMap<>();
    private List<Bounds> bounds = List.of();
    private Cell center;
    private Vec3 anchor;
    private Scan pending;
    private long retryAt;
    private int attempts;
    private boolean stale;

    ClientAuthoredPathWindow(UUID session, long revision) {
        this.session = session;
        this.revision = revision;
    }

    void clear() {
        center = null;
        anchor = null;
        cells.clear();
        bounds = List.of();
        pending = null;
    }

    void locate(Cell next, Vec3 position, Set<Cell> nearby) {
        if (stale || !ClientPlayNetworking.canSend(Request.TYPE)) return;
        if (next.equals(center) && anchor.distanceToSqr(position) < 4) return;

        center = next;
        anchor = position;
        var ordered = new LinkedHashMap<Cell, CellScan>();
        nearby.stream().sorted(Comparator.comparingDouble(cell -> distance(cell, position))).forEach(cell -> {
            var scan = cells.get(cell);
            if (scan == null) {
                scan = new CellScan();
                scan.queued.addLast(new Scan(new Request(session, revision, Query.SECTIONS, cell, null, -1), 1));
                scan.queued.addLast(new Scan(new Request(session, revision, Query.ENTRIES, cell, null, -1), 1));
            }
            ordered.put(cell, scan);
        });
        cells.clear();
        cells.putAll(ordered);
        if (pending != null && !cells.containsKey(pending.request().cell())) pending = null;
        collectBounds();
    }

    private static double distance(Cell cell, Vec3 position) {
        double x = distance(cell.x(), position.x);
        double y = distance(cell.y(), position.y);
        double z = distance(cell.z(), position.z);
        return x * x + y * y + z * z;
    }

    private static double distance(long index, double coordinate) {
        double min = (double) index * Cell.SIZE;
        return Math.max(0, Math.max(min - coordinate, coordinate - (min + Cell.SIZE)));
    }

    boolean pending() {
        return pending != null;
    }

    boolean tick() {
        if (pending == null) {
            for (var scan : cells.values()) {
                pending = scan.queued.pollFirst();
                if (pending != null) break;
            }
            attempts = 0;
            retryAt = 0;
        }
        if (pending == null) return false;

        long now = System.nanoTime();
        if (now < retryAt) return true;
        if (++attempts > 3) {
            pending = null;
            return false;
        }

        retryAt = now + RETRY_NANOS;
        ClientPlayNetworking.send(pending.request());
        return true;
    }

    void accept(Page page) {
        if (pending == null || !pending.request().equals(page.request())) return;
        if (page.status() == Status.UNAVAILABLE) return;

        var scan = pending;
        pending = null;
        if (page.status() == Status.STALE) {
            clear();
            stale = true;
            return;
        }

        var request = scan.request();
        var cell = cells.get(request.cell());
        var received = new ArrayList<Bounds>();
        try {
            for (var row : page.rows()) {
                var box = switch (row) {
                    case Section section -> {
                        var sectionBounds = section.bounds();
                        yield box(sectionBounds.min(), sectionBounds.max());
                    }
                    case EntryRegion entry -> box(entry.min(), entry.max());
                    default -> throw new IllegalArgumentException("Unexpected authored path row");
                };
                received.add(new Bounds(request.query(), box));
            }
        } catch (IllegalArgumentException invalid) {
            return;
        }
        if (!received.isEmpty()) {
            cell.bounds.addAll(received);
            collectBounds();
        }
        if (!page.exhausted() && scan.page() < PAGES_PER_QUERY) {
            cell.queued.addLast(new Scan(new Request(session, revision, request.query(), request.cell(), null, page.through()), scan.page() + 1));
        }
    }

    List<Bounds> bounds(Vec3 position) {
        return cells.containsKey(Cell.containing(position.x, position.y, position.z)) ? bounds : List.of();
    }

    private void collectBounds() {
        var unique = new LinkedHashSet<Bounds>();
        for (var scan : cells.values()) unique.addAll(scan.bounds);
        bounds = List.copyOf(unique);
    }

    private static AABB box(Position min, Position max) {
        return new AABB(min.x(), min.y(), min.z(), max.x(), max.y(), max.z());
    }
}
