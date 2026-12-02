package net.methanium.veiled.game.mechanics.status;

import java.util.UUID;
import java.util.Objects;
import net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance;

public final class StatusInstance {
    private final StatusDefinition definition;
    private final EffectProvenance source;
    private final int appliedRound;
    private final StatusLifetime lifetime;
    private final int remainingRounds;

    public StatusInstance(StatusDefinition definition, EffectProvenance source, int appliedRound, int remainingRounds) {
        this(definition, source, appliedRound, remainingRounds, new StatusLifetime.DefinitionDefault());
    }

    public StatusInstance(StatusDefinition definition, EffectProvenance source, int appliedRound, int remainingRounds,
            StatusLifetime lifetime) {
        this.definition = Objects.requireNonNull(definition);
        this.source = Objects.requireNonNull(source);
        this.appliedRound = appliedRound;
        this.lifetime = Objects.requireNonNull(lifetime);
        this.remainingRounds =
            remainingRounds;
    }

    public StatusDefinition definition() {
        return definition;
    }

    public EffectProvenance source() { return source; }
    public UUID sourceActor() { return source.actor(); }
    public int appliedRound() { return appliedRound; }
    public StatusLifetime lifetime() { return lifetime; }

    public int remainingRounds() {
        return remainingRounds;
    }

    StatusInstance afterRound() {
        return new StatusInstance(definition, source, appliedRound, remainingRounds - 1, lifetime);
    }
}
