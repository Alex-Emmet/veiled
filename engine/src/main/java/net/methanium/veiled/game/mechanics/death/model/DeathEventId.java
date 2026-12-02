package net.methanium.veiled.game.mechanics.death.model;

import java.util.UUID;

public record DeathEventId(UUID matchId, long sequence) {
    public DeathEventId {
        if (matchId == null || sequence < 0) throw new IllegalArgumentException("Invalid death event identity");
    }
}
