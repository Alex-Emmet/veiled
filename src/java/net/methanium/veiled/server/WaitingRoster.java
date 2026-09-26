package net.methanium.veiled.server;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class WaitingRoster {
    private final Set<UUID> members = new LinkedHashSet<>();

    public boolean join(UUID playerId) { return members.add(playerId); }
    public boolean leave(UUID playerId) { return members.remove(playerId); }
    public boolean contains(UUID playerId) { return members.contains(playerId); }
    public List<UUID> members() { return List.copyOf(members); }
    public int size() { return members.size(); }
}
