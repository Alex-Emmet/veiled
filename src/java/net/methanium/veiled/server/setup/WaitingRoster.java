package net.methanium.veiled.server.setup;

import net.methanium.veiled.connection.JoinState;

import net.methanium.veiled.server.connection.*;

import net.methanium.veiled.server.*;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class WaitingRoster {
    public record Entry(UUID playerId, String lastKnownName, JoinState state) {}

    public record Snapshot(List<UUID> participants, Set<UUID> connectedParticipants,
            Map<UUID, String> names) {
        public Snapshot {
            participants = List.copyOf(participants);
            connectedParticipants = Set.copyOf(connectedParticipants);
            names = Map.copyOf(names);
        }
    }

    private final Map<UUID, Entry> entries = new LinkedHashMap<>();

    public JoinState state(UUID playerId) {
        Entry entry = entries.get(playerId);
        return entry == null ? JoinState.UNDECIDED : entry.state();
    }

    public boolean remember(UUID playerId, String name) {
        Entry previous = entries.get(playerId);
        JoinState state = previous == null ? JoinState.UNDECIDED : previous.state();
        Entry next = new Entry(playerId, name, state);
        if (next.equals(previous)) return false;
        entries.put(playerId, next);
        return true;
    }

    public boolean setState(UUID playerId, String name, JoinState state) {
        Entry previous = entries.get(playerId);
        String effectiveName = name;
        if ((effectiveName == null || effectiveName.isBlank()) && previous != null)
            effectiveName = previous.lastKnownName();
        if (effectiveName == null || effectiveName.isBlank()) effectiveName = playerId.toString();
        Entry next = new Entry(playerId, effectiveName, state);
        if (next.equals(previous)) return false;
        entries.put(playerId, next);
        return true;
    }

    public boolean participates(UUID playerId, boolean online) {
        return state(playerId).participates(online);
    }

    public List<Entry> entries() { return List.copyOf(entries.values()); }
    public Optional<Entry> find(UUID playerId) { return Optional.ofNullable(entries.get(playerId)); }
    public Optional<Entry> findByName(String name) {
        String normalized = name.toLowerCase(Locale.ROOT);
        return entries.values().stream().filter(entry -> entry.lastKnownName()
            .toLowerCase(Locale.ROOT).equals(normalized)).findFirst();
    }

    public void restore(UUID playerId, String name, JoinState state) {
        entries.put(playerId, new Entry(playerId, name, state));
    }

    public Snapshot snapshot(Map<UUID, String> onlinePlayers) {
        Set<UUID> online = onlinePlayers.keySet();
        LinkedHashSet<UUID> included = new LinkedHashSet<>();
        for (UUID playerId : online) if (state(playerId).participates(true)) included.add(playerId);
        for (Entry entry : entries.values())
            if (entry.state() == JoinState.EXPLICIT_YES) included.add(entry.playerId());
        List<UUID> participants = included.stream().sorted(Comparator.comparing(UUID::toString)).toList();
        Set<UUID> connected = participants.stream().filter(online::contains)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        Map<UUID, String> names = new LinkedHashMap<>();
        for (UUID id : participants) {
            String name = onlinePlayers.get(id);
            if (name == null) name = find(id).map(Entry::lastKnownName).orElse(id.toString());
            names.put(id, name);
        }
        return new Snapshot(participants, connected, names);
    }
}
