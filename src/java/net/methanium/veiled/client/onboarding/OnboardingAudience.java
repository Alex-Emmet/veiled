package net.methanium.veiled.client.onboarding;

import java.util.UUID;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.gui.screens.Screen;

final class OnboardingAudience {
    private OnboardingAudience() {}

    static UUID observerSession;
    static UUID observerMatch;
    static ClientRoomSession.Token observerConnection;
    static boolean observerEnded;
    static long observerPortalTick;
    static Screen recapScreen;
    static ClientRoomSession.Token recapConnection;
    static long recapExposureTick;

    static void clearObserver() {
        observerSession = null;
        observerMatch = null;
        observerConnection = null;
        observerEnded = false;
        observerPortalTick = 0;
    }

}
