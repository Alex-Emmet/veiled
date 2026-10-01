package net.methanium.veiled.game.status;

import java.util.UUID;
import java.util.Objects;
import net.methanium.veiled.game.action.EffectProvenance;

public final class StatusInstance {
    private final StatusDefinition definition;
    private final EffectProvenance source;
    private final int appliedRound;
    private int remainingRounds;

    public StatusInstance(StatusDefinition definition, EffectProvenance source, int appliedRound, int remainingRounds) {
        this.definition = Objects.requireNonNull(definition);
        this.source = Objects.requireNonNull(source);
        this.appliedRound = appliedRound;
        this.remainingRounds =
            remainingRounds;
    }

    public StatusDefinition definition() {
        return definition;
    }

    public EffectProvenance source() { return source; }
    public UUID sourceActor() { return source.actor(); }
    public int appliedRound() { return appliedRound; }

    public int remainingRounds() {
        return remainingRounds;
    }

    public void decrementRound() {
        if (remainingRounds > 0) {
            remainingRounds--;
        }
    }
}
