package net.methanium.veiled.game.knowledge.information.lunatic;

import java.util.Objects;
import java.util.UUID;

public record LunaticEpisode(UUID playerId, int roleGeneration) {
    public LunaticEpisode {
        Objects.requireNonNull(playerId);
        if (roleGeneration < 0) throw new IllegalArgumentException("Negative role generation");
    }
}
