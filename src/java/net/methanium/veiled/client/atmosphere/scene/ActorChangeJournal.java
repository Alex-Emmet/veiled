package net.methanium.veiled.client.atmosphere.scene;

import java.util.ArrayDeque;
import java.util.HashMap;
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

    private record Change(long revision, Bounds bounds) {}

    private final int capacity;
    private final ArrayDeque<Change> changes = new ArrayDeque<>();
    private Map<Integer, Bounds> publishedBounds = new HashMap<>();
    private Map<Integer, Bounds> pendingBounds = new HashMap<>();
    private long revision, oldest;
    private boolean complete;

    ActorChangeJournal(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("Empty actor history");
        this.capacity = capacity;
    }

    void begin() {
        revision = Math.incrementExact(revision);
        pendingBounds.clear();
    }

    void add(int actor, Bounds bounds, boolean unchanged) {
        var old = publishedBounds.remove(actor);
        pendingBounds.put(actor, bounds);
        if (old == null || !unchanged || !old.equals(bounds)) append(old == null ? bounds : old.union(bounds));
    }

    private void append(Bounds bounds) {
        if (changes.size() == capacity) oldest = changes.removeFirst().revision();
        changes.addLast(new Change(revision, bounds));
    }

    void finish(boolean complete) {
        if (complete) {
            publishedBounds.values().forEach(this::append);
        } else {
            changes.clear();
            oldest = revision;
        }
        var old = publishedBounds;
        publishedBounds = pendingBounds;
        pendingBounds = old;
        this.complete = complete;
    }

    boolean unchangedSince(long validated, Bounds bounds) {
        if (!complete || validated < oldest || validated > revision) return false;
        for (var change : changes) {
            if (change.revision() > validated && change.bounds().intersects(bounds)) return false;
        }
        return true;
    }

    long revision() { return revision; }

    int retainedChanges() { return changes.size(); }
}
