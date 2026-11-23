package net.methanium.veiled.network.view.gameplay.participant;

import java.util.Objects;

public record ChoiceProgressView(ChoiceViewState state, AbilityTargetData acceptedTarget, String timingTranslationKey) {
    public ChoiceProgressView {
        Objects.requireNonNull(state);
        Objects.requireNonNull(timingTranslationKey);
        if (state == ChoiceViewState.AWAITING_INPUT && acceptedTarget != null)
            throw new IllegalArgumentException("Awaiting choice cannot have an accepted target");
    }
}
