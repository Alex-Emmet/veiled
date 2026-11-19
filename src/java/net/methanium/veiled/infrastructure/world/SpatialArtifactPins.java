package net.methanium.veiled.infrastructure.world;

import java.util.*;

public final class SpatialArtifactPins {
    private final Map<String, Map<Long, Integer>> pins = new HashMap<>();
    private boolean readable = true;
    public synchronized AutoCloseable pin(String template, long revision) {
        pins.computeIfAbsent(template, ignored -> new HashMap<>()).merge(revision, 1, Integer::sum);
        return new AutoCloseable() {
            private boolean closed;
            @Override public void close() {
                synchronized (SpatialArtifactPins.this) {
                    if (closed) return;
                    closed = true;
                    var revisions = pins.get(template);
                    if (revisions.merge(revision, -1, Integer::sum) == 0) revisions.remove(revision);
                    if (revisions.isEmpty()) pins.remove(template);
                }
            }
        };
    }
    public synchronized boolean pinned(String template, long revision) { return !readable || pins.getOrDefault(template, Map.of()).containsKey(revision); }
    public synchronized boolean references(String template) { return !readable || pins.containsKey(template); }
    public synchronized void unreadable() { readable = false; }
}
