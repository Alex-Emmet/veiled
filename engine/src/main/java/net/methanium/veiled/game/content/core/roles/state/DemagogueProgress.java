package net.methanium.veiled.game.content.core.roles.state;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

public record DemagogueProgress(Set<UUID> executedPlayers) {
    public DemagogueProgress {
        executedPlayers = Set.copyOf(executedPlayers);
    }

    public static DemagogueProgress empty() {
        return new DemagogueProgress(Set.of());
    }

    public DemagogueProgress with(UUID player) {
        var next = new LinkedHashSet<>(executedPlayers);
        next.add(player);
        return new DemagogueProgress(next);
    }

    public int count() {
        return executedPlayers.size();
    }
}
