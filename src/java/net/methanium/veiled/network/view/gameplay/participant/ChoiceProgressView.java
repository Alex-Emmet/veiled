package net.methanium.veiled.network.view.gameplay.participant;

import java.util.Objects;

public record ChoiceProgressView(ChoiceViewState state, AbilityTargetData acceptedTarget,
        String timingTranslationKey, ChoiceDeadlineView inputDeadline) {
    public ChoiceProgressView {
        Objects.requireNonNull(state);
        Objects.requireNonNull(timingTranslationKey);
        if (state == ChoiceViewState.AWAITING_INPUT && acceptedTarget != null)
            throw new IllegalArgumentException("Awaiting choice cannot have an accepted target");
        if (state != ChoiceViewState.AWAITING_INPUT && inputDeadline != null)
            throw new IllegalArgumentException("Completed input cannot have a response timer");
    }

    public ChoiceProgressView(ChoiceViewState state, AbilityTargetData acceptedTarget, String timingTranslationKey) {
        this(state, acceptedTarget, timingTranslationKey, null);
    }
}
