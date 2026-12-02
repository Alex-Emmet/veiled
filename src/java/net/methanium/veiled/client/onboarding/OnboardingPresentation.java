package net.methanium.veiled.client.onboarding;

import net.minecraft.client.Minecraft;

final class OnboardingPresentation {
    private static final int GUIDED_WAIT_TICKS = 240;

    private OnboardingPresentation() {}

    static boolean advance(OnboardingRuntime runtime, Minecraft client, boolean current) {
        if (runtime.active == null) return false;
        if (!current) return true;
        if (!OnboardingPolicy.visible(client)) {
            runtime.stopAudio();
            runtime.audioAttempted = false;
            return false;
        }
        if (runtime.waitingForNavigation) {
            return runtime.rendered && ++runtime.interactionWaitTicks >= GUIDED_WAIT_TICKS;
        }
        boolean read = runtime.rendered && ++runtime.visibleTicks >= runtime.readingBudget;
        boolean heard = runtime.playback != null && runtime.playback.lease().equals(runtime.audioLease())
            && runtime.playback.outcome() == OnboardingNarration.Outcome.FINISHED;
        if (!read && !heard) return false;
        OnboardingTriggers.PROGRESS.presented(runtime.active);
        if (runtime.activeToken != 0 && runtime.scheduler.waitsForInteraction(runtime.activeToken) && runtime.rendered) {
            runtime.waitingForNavigation = true;
            runtime.scheduler.waitForInteraction(runtime.activeToken);
            runtime.visibleTicks = 0;
            runtime.stopAudio();
            return false;
        }
        return true;
    }

    static boolean hasOutput(String clip, Minecraft client) {
        return OnboardingTracks.caption(clip, client) != null
            && (OnboardingTriggers.PROGRESS.preference("subtitlesEnabled")
                || OnboardingTriggers.PROGRESS.preference("recordedNarrationEnabled") && OnboardingTracks.sound(clip, client) != null);
    }
}
