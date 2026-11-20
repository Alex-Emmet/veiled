package net.methanium.veiled.client.onboarding;

import java.util.UUID;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.audience.ObserverMode;
import net.methanium.veiled.client.onboarding.model.OnboardingScope;
import net.methanium.veiled.client.recap.ClientMatchRecapStore;
import net.methanium.veiled.client.screen.recap.MatchRecapScreen;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.minecraft.client.Minecraft;

final class OnboardingAudience {
    UUID observerSession;
    UUID observerMatch;
    ClientRoomSession.Token observerConnection;
    ObserverMode observerMode;
    boolean observerEnded;
    long observerPortalTick;
    Screen recapScreen;
    OnboardingScope.Recap recapScope;
    ClientMatchRecapStore.Entry recapEntry;
    long recapExposureTick;

    OnboardingScope.Observer observerScope() {
        return observerSession == null || observerMatch == null || observerMode == null ? null
            : new OnboardingScope.Observer(observerConnection, observerSession, observerMatch, observerMode);
    }

    boolean currentObserver(Minecraft client) {
        var observer = ClientAudienceState.view();
        return observerScope() != null && !observerEnded && observer != null
            && observerSession.equals(ClientAudienceState.observerSessionId())
            && observerMatch.equals(ClientAudienceState.matchId())
            && observerMode == ClientAudienceState.mode()
            && ClientRoomSession.token().equals(observerConnection)
            && ClientAudienceState.isLocalOrdinaryObserver() && ClientAudienceState.inObservedMatch()
            && (client.gui.screen() == null || client.gui.screen() instanceof net.methanium.veiled.client.screen.ObserverScreen)
            && observer.match().phase() != net.methanium.veiled.game.session.state.MatchPhase.GAME_END;
    }

    boolean currentRecap(Minecraft client, long tick) {
        return recapScope != null && recapScreen == client.gui.screen() && tick - recapExposureTick <= 2
            && recapScreen instanceof MatchRecapScreen recap && recap.ownsConnection()
            && ClientRoomSession.token().equals(recapScope.connection()) && ClientMatchRecapStore.get(recapScope.key()) == recapEntry;
    }

    void exposeRecap(Screen screen, long tick) {
        if (!(screen instanceof MatchRecapScreen recap) || !recap.ownsConnection()) return;
        var entry = ClientMatchRecapStore.get(recap.key());
        if (entry == null || entry.recap == null) return;
        recapScreen = screen;
        recapScope = new OnboardingScope.Recap(ClientRoomSession.token(), recap.key(), recap.connectionGeneration());
        recapEntry = entry;
        recapExposureTick = tick;
    }

    void clearObserver() {
        observerSession = null;
        observerMatch = null;
        observerConnection = null;
        observerMode = null;
        observerEnded = false;
        observerPortalTick = 0;
    }

}
