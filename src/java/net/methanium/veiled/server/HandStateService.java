package net.methanium.veiled.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.meeting.HandState;

public final class HandStateService {
    private final Map<UUID, HandState> states = new HashMap<>();

    public HandState get(UUID player) { return states.getOrDefault(player, HandState.DOWN); }

    public HandState toggle(UUID player) {
        return toggle(player, HandState.UP);
    }

    public HandState toggle(UUID player, HandState gesture) {
        HandState next = get(player) == gesture ? HandState.DOWN : gesture;
        set(player, next);
        return next;
    }

    public void set(UUID player, HandState state) {
        if (state == HandState.DOWN) states.remove(player);
        else states.put(player, state);
    }
    public void clear(UUID player) { states.remove(player); }
    public Map<UUID, HandState> snapshot() { return Map.copyOf(states); }
    public Map<UUID, HandState> clearAll() {
        Map<UUID, HandState> previous = Map.copyOf(states);
        states.clear();
        return previous;
    }
}
