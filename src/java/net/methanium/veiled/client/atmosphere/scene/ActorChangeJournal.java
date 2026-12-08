package net.methanium.veiled.client.atmosphere.scene;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ActorChangeJournal {
    record Bounds(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        Bounds {
            if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                    || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)
                    || minX > maxX || minY > maxY || minZ > maxZ) {
                throw new IllegalArgumentException("Invalid actor bounds");
            }
        }

        Bounds union(Bounds other) {
            return new Bounds(Math.min(minX, other.minX), Math.min(minY, other.minY), Math.min(minZ, other.minZ),
                Math.max(maxX, other.maxX), Math.max(maxY, other.maxY), Math.max(maxZ, other.maxZ));
        }

        boolean intersects(Bounds other) {
            return minX <= other.maxX && maxX >= other.minX
                && minY <= other.maxY && maxY >= other.minY
                && minZ <= other.maxZ && maxZ >= other.minZ;
        }
    }

    record ChangedRegion(long revision, Bounds bounds, int actor) {}

    record Snapshot(long revision, long oldestRetained, boolean complete, List<ChangedRegion> regions) {
        Snapshot {
            regions = List.copyOf(regions);
        }
    }

    private final int capacity;
    private final List<ChangedRegion> pendingChanges = new ArrayList<>();
    private Map<Integer, Bounds> publishedBounds = new HashMap<>();
    private Map<Integer, Bounds> pendingBounds = new HashMap<>();
    private Snapshot published = new Snapshot(0, 0, false, List.of());

    ActorChangeJournal(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("Empty actor history");
        this.capacity = capacity;
    }

    void begin() {
        pendingBounds.clear();
        pendingChanges.clear();
    }

    boolean add(int actor, Bounds bounds, boolean unchanged) {
        var old = publishedBounds.get(actor);
        if (pendingBounds.putIfAbsent(actor, bounds) != null) return false;
        if (old == null || !unchanged || !old.equals(bounds)) {
            pendingChanges.add(new ChangedRegion(published.revision() + 1, old == null ? bounds : old.union(bounds), actor));
        }
        return true;
    }

    void finish(boolean complete) {
        commit(propose(complete));
    }

    Snapshot propose(boolean complete) {
        long revision = Math.incrementExact(published.revision());
        if (!complete) return new Snapshot(revision, revision, false, List.of());

        var regions = new ArrayList<>(published.regions());
        regions.addAll(pendingChanges);
        for (var entry : publishedBounds.entrySet()) {
            if (!pendingBounds.containsKey(entry.getKey())) {
                regions.add(new ChangedRegion(revision, entry.getValue(), entry.getKey()));
            }
        }
        int dropped = Math.max(0, regions.size() - capacity);
        long oldest = dropped == 0 ? published.oldestRetained() : regions.get(dropped - 1).revision();
        return new Snapshot(revision, oldest, true, regions.subList(dropped, regions.size()));
    }

    void commit(Snapshot publication) {
        var old = publishedBounds;
        publishedBounds = pendingBounds;
        pendingBounds = old;
        published = publication;
    }

    boolean unchangedSince(long validated, Bounds bounds) {
        if (!published.complete() || validated < published.oldestRetained() || validated > published.revision()) return false;
        for (var change : published.regions()) {
            if (change.revision() > validated && change.bounds().intersects(bounds)) return false;
        }
        return true;
    }

    boolean unchangedSince(long validated) {
        return published.complete() && validated >= published.oldestRetained() && validated <= published.revision()
            && published.regions().stream().noneMatch(change -> change.revision() > validated);
    }

    long revision() { return published.revision(); }

    int retainedChanges() { return published.regions().size(); }
}
