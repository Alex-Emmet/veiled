package net.methanium.veiled.game.death;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.action.LethalAttempt;

public record DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources,
        boolean replaceable, List<LethalAttempt> attempts) {
    public DeathRequest {
        sources = List.copyOf(sources);
        attempts = List.copyOf(attempts);
    }

    public DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources, boolean replaceable) {
        this(victim, cause, sources, replaceable, List.of());
    }

    public DeathRequest merge(DeathRequest other) {
        if (!victim.equals(other.victim)) throw new IllegalArgumentException("Cannot merge different victims");
        return new DeathRequest(victim, cause,
            java.util.stream.Stream.concat(sources.stream(), other.sources.stream()).toList(),
            replaceable && other.replaceable,
            java.util.stream.Stream.concat(attempts.stream(), other.attempts.stream()).toList());
    }
}
