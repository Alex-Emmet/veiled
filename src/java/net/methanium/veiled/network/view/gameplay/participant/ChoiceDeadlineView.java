package net.methanium.veiled.network.view.gameplay.participant;

import java.util.Objects;

public record ChoiceDeadlineView(long sampledTick, long remainingTicks, boolean running, String expiryTranslationKey) {
    public ChoiceDeadlineView {
        if (remainingTicks < 0) throw new IllegalArgumentException("Negative choice time");
        Objects.requireNonNull(expiryTranslationKey);
    }
}
