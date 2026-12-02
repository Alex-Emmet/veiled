package net.methanium.veiled.game.session.state;

import java.util.Objects;
import java.util.UUID;

public record MatchId(UUID value) {
    public MatchId {
        Objects.requireNonNull(value);
    }

    public static MatchId create() {
        return new MatchId(UUID.randomUUID());
    }

    public static MatchId of(UUID value) {
        return new MatchId(value);
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
