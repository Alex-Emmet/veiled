package net.methanium.veiled.server;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.presentation.*;

import java.util.UUID;
import java.util.function.Supplier;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.server.audience.MatchAudienceService;
import net.methanium.veiled.server.observer.*;
import net.methanium.veiled.server.spatial.PlayerSceneTransitionService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

final class ObserverAssembly {
    private ObserverAssembly() {}

    static ObserverCoordinator create(MinecraftServer server, MatchAudienceService observers,
            PlayerVisibilityService visibility, PlayerTabPresentationService tabs, Supplier<GameSession> requireSession,
            Supplier<net.methanium.veiled.server.lifecycle.ActiveMatch> currentMatch, MapAdministrationService mapAdmin,
            MapEditorWorldController editorWorlds, MapPreviewCoordinator previews, PlayerSceneTransitionService scenes,
            WaitingRoomCoordinator room, PlayerConnectionCoordinator connections, Runnable publishModeration, Runnable refreshVoice) {
        return new ObserverCoordinator(server, observers, new ObserverPresentation() {
            public void prepareVisibility(UUID id) { visibility.prepare(id); }
            public void finishVisibilityPreparation(UUID id) { visibility.prepared(id); }
            public void publishTabs(boolean force) { tabs.publish(force); }
            public void sendTabs(ServerPlayer player) { tabs.send(player); }
        }, new ObserverAdmissionAccess() {
            public GameSession requireSession() { return requireSession.get(); }
            public ActiveMatch activeMatch() {
                var active = currentMatch.get();
                return active == null ? null : new ActiveMatch(active.session(), active.runtimeMap().level(), active.runtimeMap().definition().daySpawn());
            }
            public boolean hasWorkspace(UUID id) {
                return mapAdmin.hasActiveSession(id) || editorWorlds.hasPendingPreparation(id) || previews.hasMapPreview(id);
            }
        }, new ObserverTransitions() {
            public void leaveScene(ServerPlayer player) { scenes.leave(player); }
            public void beginWaitingPlacement(UUID id) { room.beginWaitingPlacement(id); }
            public void observerActivated(ServerPlayer player) { room.observerActivated(player); }
            public void prepareWaitingPlayer(ServerPlayer player) { connections.prepareWaitingPlayer(player); }
        }, new ObserverToolkitService(server, observers), publishModeration, refreshVoice);
    }
    static Runnable voiceRefresh(MinecraftServer server, net.methanium.veiled.server.lifecycle.MatchRuntimeOwner runtime,
            MatchAudienceService audience) {
        return () -> {
            var active = runtime.active();
            if (active == null) return;
            var session = active.session();
            var participants = session.players().stream().map(player -> server.getPlayerList().getPlayer(player.id()))
                .filter(java.util.Objects::nonNull).filter(player -> player.level() == active.runtimeMap().level()).toList();
            var normal = observerPlayers(server, audience, active, net.methanium.veiled.audience.ObserverMode.NORMAL);
            var admins = observerPlayers(server, audience, active, net.methanium.veiled.audience.ObserverMode.ADMIN);
            net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).synchronize(
                active.runtime().acoustics().contextId(), participants, normal, admins);
        };
    }

    private static java.util.List<ServerPlayer> observerPlayers(MinecraftServer server, MatchAudienceService audience,
            net.methanium.veiled.server.lifecycle.ActiveMatch active, net.methanium.veiled.audience.ObserverMode mode) {
        return audience.entries().stream().filter(entry -> entry.mode() == mode
                && entry.matchId().equals(active.session().matchId()) && !active.session().finished())
            .map(entry -> server.getPlayerList().getPlayer(entry.playerId())).filter(java.util.Objects::nonNull)
            .filter(player -> player.level() == active.runtimeMap().level()).toList();
    }

}
