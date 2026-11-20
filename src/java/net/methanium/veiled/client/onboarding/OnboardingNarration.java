package net.methanium.veiled.client.onboarding;

import net.methanium.veiled.client.onboarding.model.OnboardingScope;
import net.minecraft.resources.Identifier;

interface OnboardingNarration {
    record Lease(OnboardingScope scope, long presentation, long resources) {}
    enum Outcome { PLAYING, FINISHED, FAILED }

    interface Playback extends AutoCloseable {
        Lease lease();
        Outcome outcome();
        @Override void close();
    }

    Playback play(Lease lease, Identifier sound);
}
