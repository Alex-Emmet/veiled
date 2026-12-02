package net.methanium.veiled.game.participant.admin;

import java.util.Objects;
import java.util.UUID;

public record AdminActor(UUID playerId, String name) {
    public AdminActor {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) throw new IllegalArgumentException("Empty actor name");
    }

    public boolean playerSource() { return playerId != null; }
}
