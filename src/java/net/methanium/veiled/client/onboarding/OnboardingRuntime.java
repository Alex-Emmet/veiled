package net.methanium.veiled.client.onboarding;

import net.methanium.veiled.client.session.ClientRoomSession;

final class OnboardingRuntime implements AutoCloseable {
    final ClientRoomSession.Token token;
    OnboardingMatchContext participant = new OnboardingMatchContext();
    final OnboardingAudience audience = new OnboardingAudience();
    final OnboardingAnchors anchors = new OnboardingAnchors(this);
    OnboardingExposureStore exposures = new OnboardingExposureStore(this);
    final OnboardingSurfaceExposures surfaces = new OnboardingSurfaceExposures(this);
    final OnboardingScheduler scheduler = new OnboardingScheduler(this);
    final OnboardingTriggers triggers = new OnboardingTriggers(this);
    long resourceGeneration;
    long presentationGeneration;
    long narratedGeneration = -1;
    long viewportRevision;
    java.util.List<net.methanium.veiled.client.screen.widgets.UiRect> layoutProtection = java.util.List.of();
    boolean layoutFailed;
    boolean audioAttempted;
    final OnboardingNarration narration = new MinecraftOnboardingNarration();
    OnboardingNarration.Playback playback;
    OnboardingNarration.Lease audioLease() { return new OnboardingNarration.Lease(activeScope, presentationGeneration, resourceGeneration); }
    void stopAudio() {
        if (playback != null) playback.close();
        playback = null;
    }
    final java.util.Set<String> layoutDeferred = new java.util.HashSet<>();
    int readingBudget;
    OnboardingCaptionControls controls;
    long activeToken;
    String active;
    record PassiveOccurrence(net.methanium.veiled.client.onboarding.model.OnboardingScope scope, String clip, Object subject) {}
    final java.util.Set<PassiveOccurrence> deferredPassive = new java.util.HashSet<>();
    Object passiveSubject;

    boolean deferred(net.methanium.veiled.client.onboarding.model.OnboardingScope scope, String clip, Object subject) {
        return deferredPassive.contains(new PassiveOccurrence(scope, clip, subject));
    }
    net.minecraft.client.gui.screens.Screen surface;
    String lastPresented;
    net.methanium.veiled.client.onboarding.model.OnboardingScope lastPresentedScope;
    net.methanium.veiled.client.onboarding.model.OnboardingScope activeScope;
    boolean replayRequested;
    int visibleTicks;
    int interactionWaitTicks;
    boolean rendered;
    boolean waitingForRoleLink;
    boolean waitingForNavigation;

    OnboardingRuntime(ClientRoomSession.Token token) { this.token = token; }

    void clearParticipant() {
        participant = new OnboardingMatchContext();
        anchors.invalidate();
        exposures = new OnboardingExposureStore(this);
        scheduler.clear();
        lastPresented = null;
        lastPresentedScope = null;
        replayRequested = false;
        layoutDeferred.clear();
    }

    @Override public void close() {
        stopAudio();
        anchors.invalidate();
        scheduler.clear();
        if (controls != null) controls.hide();
        controls = null;
        active = null;
        lastPresented = null;
        replayRequested = false;
    }
}
