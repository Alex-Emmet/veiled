package net.methanium.veiled.infrastructure.world;

import java.util.*;

public final class SpatialArtifactPins {
    public interface Pin extends AutoCloseable {
        @Override void close();
    }

    public record ArtifactKey(String template, long revision) {}

    private final Map<String, Map<Long, Integer>> pins = new HashMap<>();
    private final Map<String, Set<ArtifactKey>> retainedByOwner = new HashMap<>();
    private final Map<String, Map<Long, Integer>> retained = new HashMap<>();
    private final Set<String> unreadable = new HashSet<>();

    public synchronized Pin pin(String template, long revision) {
        update(pins, new ArtifactKey(template, revision), 1);
        return new Pin() {
            private boolean closed;
            @Override public void close() {
                synchronized (SpatialArtifactPins.this) {
                    if (closed) return;
                    closed = true;
                    update(pins, new ArtifactKey(template, revision), -1);
                }
            }
        };
    }
    public synchronized void retain(String owner, Set<ArtifactKey> keys, boolean complete) {
        var next = Set.copyOf(keys);
        var old = next.isEmpty() ? retainedByOwner.remove(owner) : retainedByOwner.put(owner, next);
        if (old != null) old.forEach(key -> update(retained, key, -1));
        next.forEach(key -> update(retained, key, 1));
        if (complete) unreadable.remove(owner);
        else unreadable.add(owner);
    }

    public synchronized boolean pinned(String template, long revision) {
        return !unreadable.isEmpty() || activelyPinned(template, revision)
            || retained.getOrDefault(template, Map.of()).containsKey(revision);
    }

    public synchronized boolean activelyPinned(String template, long revision) {
        return pins.getOrDefault(template, Map.of()).containsKey(revision);
    }

    public synchronized boolean references(String template) {
        return !unreadable.isEmpty() || pins.containsKey(template) || retained.containsKey(template);
    }

    public synchronized void unreadable(String owner) {
        unreadable.add(owner);
    }

    public synchronized boolean retentionComplete() { return unreadable.isEmpty(); }

    public synchronized void unreadable() {
        unreadable("primary-lobby-installer");
    }

    private static void update(Map<String, Map<Long, Integer>> index, ArtifactKey key, int delta) {
        var revisions = index.computeIfAbsent(key.template(), ignored -> new HashMap<>());
        if (revisions.merge(key.revision(), delta, Integer::sum) == 0) revisions.remove(key.revision());
        if (revisions.isEmpty()) index.remove(key.template());
    }
}
