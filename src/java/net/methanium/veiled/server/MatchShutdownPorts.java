package net.methanium.veiled.server;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.lifecycle.ActiveMatch;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;

final class MatchShutdownPorts {
    interface Runtime {
        GameSession session();
        ActiveMatch active();
        boolean pending();
        void cancelPending();
        void advancePending(long tick);
        void retire(ActiveMatch active);
        long tick();
        boolean await(CompletableFuture<?> completion, ShutdownDeadline deadline);
    }
    interface Worlds {
        boolean evacuate(MatchId match);
        void restoreLocator(RuntimeMap runtime);
        boolean advanceRelease(RuntimeMap runtime);
        boolean advanceShutdownRelease(RuntimeMap runtime);
        PreparationLimits preparationLimits();
        boolean cleanupPending();
        int retryEditors();
        int retryPreviews();
        boolean shutdownEditors(ShutdownDeadline deadline);
        boolean clearPreviews(ShutdownDeadline deadline);
    }
    interface Presentation {
        void releasePause(GameSession session);
        void publishTerminalResult(GameSession session);
        net.methanium.veiled.server.recap.ServerRecapDelivery.CaptureReceipt capture(GameSession session);
        void refreshVoice();
        void captureReference(GameSession session);
        void recordEnded(UUID match);
        void publishWaiting();
        void verifyWaiting();
    }
    static final class TerminationAdmission {
        private boolean pauseReleased;
        private boolean routingRetired;
        private boolean voiceRefreshed;
        private boolean terminalOutputAttempted;

        void advance(Presentation presentation, ActiveMatch active) {
            if (!routingRetired) {
                active.runtime().acoustics().retireRouting();
                routingRetired = true;
            }
            if (!pauseReleased) {
                presentation.releasePause(active.session());
                pauseReleased = true;
            }
            if (!voiceRefreshed) {
                presentation.refreshVoice();
                voiceRefreshed = true;
            }
            if (!terminalOutputAttempted) {
                terminalOutputAttempted = true;
                try {
                    presentation.publishTerminalResult(active.session());
                } catch (RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.warn("Could not publish terminal result for {}", active.session().matchId(), failure);
                }
            }
        }
    }

    record Ports(Runtime runtime, Worlds worlds, Presentation presentation) {}
    private MatchShutdownPorts() {}
    static Ports assemble(net.methanium.veiled.server.lifecycle.MatchRuntimeOwner runtime,
            net.minecraft.server.MinecraftServer server, MatchStartupCoordinator startup,
            net.methanium.veiled.server.observer.ObserverCoordinator observers,
            net.methanium.veiled.server.match.MatchLocatorPolicy locator,
            net.methanium.veiled.infrastructure.world.api.MatchWorlds worlds,
            net.methanium.veiled.map.runtime.MapEditorWorldController editor, MapPreviewCoordinator previews,
            net.methanium.veiled.server.recap.ServerRecapDelivery recaps, WaitingVoiceService voice,
            WaitingConfigurationCoordinator configuration,
            net.methanium.veiled.server.presentation.MatchClientLifecyclePublisher lifecycle,
            PlayerTabPresentationService tabs,
            PlayerConnectionCoordinator connections, net.methanium.veiled.server.runtime.RuntimeDiagnostics diagnostics,
            net.methanium.veiled.server.match.MatchAdministrationServices administration) {
        return new Ports(new Runtime() {
            public GameSession session() { return runtime.active() == null ? null : runtime.active().session(); }
            public ActiveMatch active() { return runtime.active(); }
            public boolean pending() { return runtime.pending() != null; }
            public void cancelPending() { runtime.requestCancellation(); }
            public void advancePending(long tick) { startup.finishPendingMatchStart(tick); }
            public void retire(ActiveMatch active) { runtime.retire(runtime.retirementReceipt(active)); }
            public long tick() { return server.getTickCount(); }
            public boolean await(CompletableFuture<?> completion, ShutdownDeadline deadline) {
                return deadline.await(server, completion::isDone);
            }
        }, new Worlds() {
            public boolean evacuate(MatchId match) { return observers.evacuateMatch(match); }
            public void restoreLocator(RuntimeMap runtime) { locator.restore(runtime.level()); }
            public boolean advanceRelease(RuntimeMap runtime) { return worlds.advanceRelease(runtime); }
            public boolean advanceShutdownRelease(RuntimeMap runtime) { return worlds.advanceShutdownRelease(runtime); }
            public PreparationLimits preparationLimits() { return worlds.preparationLimits(); }
            public boolean cleanupPending() { return editor.hasDeferredCleanup() || previews.hasDeferredCleanup(); }
            public int retryEditors() { return editor.retryDeferredCleanup(); }
            public int retryPreviews() { return previews.retryDeferredPreviews(); }
            public boolean shutdownEditors(ShutdownDeadline deadline) { return editor.shutdown(deadline); }
            public boolean clearPreviews(ShutdownDeadline deadline) { return previews.clearMapPreviews(deadline); }
        }, new Presentation() {
            public void releasePause(GameSession session) {
                if (runtime.active() == null || runtime.active().session() != session) return;
                session.leavePauseForGameEnd();
                administration.clearPauseGuard();
            }
            public void publishTerminalResult(GameSession session) { recaps.publishTerminalResult(session); }
            public net.methanium.veiled.server.recap.ServerRecapDelivery.CaptureReceipt capture(GameSession session) {
                return recaps.capture(session);
            }
            public void refreshVoice() { voice.refresh(); }
            public void captureReference(GameSession session) { configuration.captureMatchReference(session); }
            public void recordEnded(UUID match) { lifecycle.recordEndedMatch(match); }
            public void publishWaiting() {
                tabs.publish(true);
                configuration.publishBookReference();
                configuration.publishLobbyPresence();
                connections.resetHands();
                lifecycle.publish(net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING,
                    lifecycle.matchId());
            }
            public void verifyWaiting() { diagnostics.verifyWaitingOwnership("match-finished"); }
        });
    }
}
