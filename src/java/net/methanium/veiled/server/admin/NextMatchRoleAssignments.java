package net.methanium.veiled.server.admin;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

// Server-thread state. Entries survive failed starts, but not a server restart.
public final class NextMatchRoleAssignments {
    public record Pin(String roleId, long revision) {
        public Pin {
            Objects.requireNonNull(roleId, "roleId");
            if (roleId.isBlank()) throw new IllegalArgumentException("Empty role ID");
        }
    }
    public record Snapshot(long revision, Map<UUID, Pin> entries) {
        public Snapshot { entries = Map.copyOf(entries); }
        public Map<UUID, String> roleIds() {
            var result = new LinkedHashMap<UUID, String>();
            entries.forEach((player, pin) -> result.put(player, pin.roleId()));
            return Map.copyOf(result);
        }
    }

    private final Map<UUID, Pin> entries = new LinkedHashMap<>();
    private long revision;

    public long revision() { return revision; }
    public Snapshot snapshot() { return new Snapshot(revision, entries); }
    public boolean set(UUID player, String roleId) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(roleId, "roleId");
        if (roleId.isBlank()) throw new IllegalArgumentException("Empty role ID");
        var previous = entries.get(player);
        if (previous != null && previous.roleId().equals(roleId)) return false;
        long next = Math.incrementExact(revision);
        entries.put(player, new Pin(roleId, next));
        revision = next;
        return true;
    }
    public boolean clear(UUID player) {
        if (!entries.containsKey(player)) return false;
        long next = Math.incrementExact(revision);
        entries.remove(player);
        revision = next;
        return true;
    }
    public boolean consume(Snapshot captured) {
        var consumed = captured.entries().entrySet().stream()
            .filter(entry -> entry.getValue().equals(entries.get(entry.getKey())))
            .map(Map.Entry::getKey).toList();
        if (consumed.isEmpty()) return false;
        long next = Math.incrementExact(revision);
        consumed.forEach(entries::remove);
        revision = next;
        return true;
    }
}
