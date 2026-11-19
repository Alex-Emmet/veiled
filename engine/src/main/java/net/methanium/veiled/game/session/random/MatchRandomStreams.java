package net.methanium.veiled.game.session.random;

import java.util.EnumMap;
import java.util.Objects;

public final class MatchRandomStreams {
    private final EnumMap<RandomDomain, GameRandom> streams = new EnumMap<>(RandomDomain.class);

    public MatchRandomStreams(long seed) {
        for (var domain : RandomDomain.values()) streams.put(domain, new GameRandom(domain.seed(seed)));
    }

    public GameRandom stream(RandomDomain domain) {
        return Objects.requireNonNull(streams.get(domain));
    }
}
