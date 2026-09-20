package net.methanium.veiled.game.status;

import java.util.UUID;

public final class StatusInstance {
    private final StatusDefinition definition;
    private final UUID source;
    private final int appliedRound;
    private int remainingRounds;

    public StatusInstance(
        StatusDefinition definition,
        int remainingRounds
    ) {
        this(definition, null, 0, remainingRounds);
    }

    public StatusInstance(StatusDefinition definition, UUID source, int appliedRound, int remainingRounds) {
        this.definition = definition;
        this.source = source;
        this.appliedRound = appliedRound;
        this.remainingRounds =
            remainingRounds;
    }

    public StatusDefinition definition() {
        return definition;
    }

    public UUID source() { return source; }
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
