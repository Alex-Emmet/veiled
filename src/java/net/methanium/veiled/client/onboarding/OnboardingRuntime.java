package net.methanium.veiled.client.onboarding;

import net.methanium.veiled.client.session.ClientRoomSession;

final class OnboardingRuntime implements AutoCloseable {
    final ClientRoomSession.Token token;
    final OnboardingScheduler scheduler = new OnboardingScheduler();
    long activeToken;
    String active;
    String lastPresented;
    boolean replayRequested;
    int visibleTicks;
    boolean rendered;
    boolean waitingForRoleLink;
    boolean waitingForNavigation;

    OnboardingRuntime(ClientRoomSession.Token token) { this.token = token; }

    @Override public void close() { scheduler.clear(); }
}
