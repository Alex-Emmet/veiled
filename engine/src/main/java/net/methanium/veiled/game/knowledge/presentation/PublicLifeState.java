package net.methanium.veiled.game.knowledge.presentation;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public final class PublicLifeState {
    private final Set<UUID> dead = new HashSet<>();

    public boolean alive(UUID playerId) {
        return !dead.contains(playerId);
    }

    public void reveal(UUID playerId, boolean actuallyAlive) {
        if (actuallyAlive) dead.remove(playerId);
        else dead.add(playerId);
    }

    public void clear() {
        dead.clear();
    }
}
