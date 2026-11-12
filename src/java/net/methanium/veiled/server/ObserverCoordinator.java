package net.methanium.veiled.server;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.network.payload.match.SessionEndedPayload;
import net.methanium.veiled.server.audience.ObserverAccessPolicy;
import net.methanium.veiled.server.audience.ObserverEntry;
import net.methanium.veiled.server.audience.ObserverMode;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

final class ObserverCoordinator {
    private final GameManager manager;
    // Privileges are revoked immediately; failed physical evacuation still owns its runtime.
    private final Map<UUID, MatchId> evacuating = new HashMap<>();
    private final Map<UUID, MatchId> endedViews = new HashMap<>();
    private boolean synchronizationPending;

    ObserverCoordinator(GameManager manager) { this.manager = manager; }

    void observe(ServerPlayer player, ObserverMode mode) {
        manager.requireSession();
        ObserverAccessPolicy.validate(manager.session(), player.getUUID(), mode,
            VeiledPermissions.canAdminister(player.createCommandSourceStack()));
        var active = manager.startup.activeMatch;
        UUID id = player.getUUID();
        if (manager.mapAdmin.hasActiveSession(id) || manager.editorWorlds.hasPendingPreparation(id)
                || manager.hasMapPreview(id) || evacuating.containsKey(id))
            throw new IllegalStateException("Leave the current workspace before observing");
        var previous = manager.observers().find(id).orElse(null);
        if (previous != null && !previous.matchId().equals(active.session().matchId()))
            throw new IllegalStateException("Stale observer association");
        ServerLevel destination = active.runtimeMap().level();
        var spawn = active.runtimeMap().definition().daySpawn();
        if (spawn == null) throw new IllegalStateException("Observer destination is unavailable");
        manager.visibility().prepare(id);
        manager.leaveScene(player);
        manager.roomPresence.beginWaitingPlacement(id);
        ObserverPortalCollisionPolicy.clear(player);
        try {
            applyState(player, mode);
            if (previous == null || player.level() != destination) {
                player.stopRiding();
                MinecraftPlayerAdapter.teleport(player, destination, spawn);
                if (player.level() != destination) throw new IllegalStateException("Observer teleport failed");
            }
            manager.observers().register(new ObserverEntry(id, active.session().matchId(), mode),
                active.session().outcome() == null && active.session().sealedRecap() == null
                    && active.session().phase() != net.methanium.veiled.game.MatchPhase.GAME_END);
            manager.roomPresence.observerActivated(player);
            endedViews.remove(id);
            if (active.session().host() instanceof MinecraftMatchHost host)
                host.viewPublisher().forgetObserver(id);
            evacuating.remove(id);
        } catch (RuntimeException failure) {
            manager.observers().remove(id);
            evacuating.put(id, active.session().matchId());
            try { evacuate(player); } catch (RuntimeException recovery) { failure.addSuppressed(recovery); }
            throw failure;
        } finally {
            if (!evacuating.containsKey(id)) manager.visibility().prepared(id);
            changed();
        }
        active.session().audit("observer_mode", id + ":" + mode);
    }

    private void applyState(ServerPlayer player, ObserverMode mode) {
        player.setGlowingTag(false);
        player.setGameMode(mode == ObserverMode.ADMIN ? GameType.CREATIVE : GameType.ADVENTURE);
        player.setInvisible(mode == ObserverMode.NORMAL);
        InventoryPolicy.clear(player);
        PlayerSafetyPolicy.enforce(player);
    }

    void leave(ServerPlayer player) {
        ObserverPortalCollisionPolicy.clear(player);
        var entry = manager.observers().find(player.getUUID()).orElse(null);
        if (entry == null && !evacuating.containsKey(player.getUUID())) return;
        if (entry != null) {
            evacuating.put(player.getUUID(), entry.matchId());
            manager.visibility().prepare(player.getUUID());
            manager.observers().remove(player.getUUID());
            clearPresentation(player, entry.matchId());
        }
        changed();
        try { evacuate(player); } finally { changed(); }
    }

    private void clearPresentation(ServerPlayer player, MatchId match) {
        if (manager.session() != null && manager.session().host() instanceof MinecraftMatchHost host)
            host.viewPublisher().forgetObserver(player.getUUID());
        endedViews.put(player.getUUID(), match);
    }

    private void evacuate(ServerPlayer player) {
        manager.connections.prepareWaitingPlayer(player);
        evacuating.remove(player.getUUID());
        manager.visibility().prepared(player.getUUID());
    }

    void disconnected(ServerPlayer player) {
        ObserverPortalCollisionPolicy.clear(player);
        manager.observers().remove(player.getUUID());
        evacuating.remove(player.getUUID());
        endedViews.remove(player.getUUID());
        manager.visibility().prepared(player.getUUID());
        changed();
    }

    void evacuateMatch(MatchId match) {
        RuntimeException failure = null;
        for (var entry : manager.observers().entries()) {
            if (!entry.matchId().equals(match)) continue;
            manager.observers().remove(entry.playerId());
            evacuating.put(entry.playerId(), match);
            manager.visibility().prepare(entry.playerId());
            var player = manager.server.getPlayerList().getPlayer(entry.playerId());
            if (player != null) {
                try { clearPresentation(player, match); }
                catch (RuntimeException exception) { failure = MatchShutdownCoordinator.appendFailure(failure, exception); }
            }
        }
        changed();
        for (var entry : List.copyOf(evacuating.entrySet())) {
            if (!entry.getValue().equals(match)) continue;
            var player = manager.server.getPlayerList().getPlayer(entry.getKey());
            if (player == null) { evacuating.remove(entry.getKey()); manager.visibility().prepared(entry.getKey()); continue; }
            try { evacuate(player); }
            catch (RuntimeException exception) {
                net.methanium.veiled.Veiled.LOGGER.warn("Observer evacuation failed for match {}, player {}, dimension {}",
                    match, player.getUUID(), player.level().dimension().identifier(), exception);
                failure = MatchShutdownCoordinator.appendFailure(failure, exception);
            }
        }
        changed();
        if (failure != null) throw failure;
        if (evacuating.containsValue(match)) throw new IllegalStateException("Observer evacuation remains pending");
    }

    List<GameManager.EvacuationStatus> pendingEvacuations() {
        return evacuating.entrySet().stream().map(entry -> {
            var player = manager.server.getPlayerList().getPlayer(entry.getKey());
            return new GameManager.EvacuationStatus(entry.getKey(), entry.getValue(),
                player == null ? "" : player.level().dimension().identifier().toString(), player != null);
        }).toList();
    }

    List<ServerPlayer> players(ObserverMode mode) {
        var session = manager.session();
        if (session == null || session.finished()) return List.of();
        return manager.observers().entries().stream()
            .filter(entry -> entry.mode() == mode && entry.matchId().equals(session.matchId()))
            .map(entry -> manager.server.getPlayerList().getPlayer(entry.playerId()))
            .filter(java.util.Objects::nonNull)
            .filter(player -> manager.isActiveMatchLevel(player.level())).toList();
    }

    void tick() {
        for (var entry : manager.observers().entries()) {
            var player = manager.server.getPlayerList().getPlayer(entry.playerId());
            if (player == null) { manager.observers().remove(entry.playerId()); changed(); continue; }
            if (manager.session() == null || manager.session().finished() || !manager.session().matchId().equals(entry.matchId())
                    || !manager.isActiveMatchLevel(player.level())) {
                try { leave(player); }
                catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.debug("Observer evacuation will retry", failure); }
                continue;
            }
            if (entry.administrative() && !VeiledPermissions.canAdminister(player.createCommandSourceStack())) {
                try { observe(player, ObserverMode.NORMAL); }
                catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Observer demotion failed; privileges revoked and evacuation queued", failure); }
                continue;
            }
            GameType expected = entry.administrative() ? GameType.CREATIVE : GameType.ADVENTURE;
            if (player.gameMode.getGameModeForPlayer() != expected) player.setGameMode(expected);
            player.setInvisible(!entry.administrative());
            player.setGlowingTag(false);
        }
        for (UUID id : List.copyOf(evacuating.keySet())) {
            var player = manager.server.getPlayerList().getPlayer(id);
            if (player == null) { evacuating.remove(id); manager.visibility().prepared(id); continue; }
            try { evacuate(player); changed(); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.debug("Observer evacuation pending", failure); }
        }
        if (synchronizationPending) synchronize();
        try {
            manager.tabs.publish(false);
            if (manager.session() != null && manager.session().host() instanceof MinecraftMatchHost host) {
                var players = new java.util.ArrayList<>(players(ObserverMode.NORMAL));
                players.addAll(players(ObserverMode.ADMIN));
                host.viewPublisher().publishObservers(players);
            }
        } catch (RuntimeException failure) {
            synchronizationPending = true;
            net.methanium.veiled.Veiled.LOGGER.debug("Observer snapshot publication will retry", failure);
        }
    }

    boolean pendingEvacuation(UUID id) { return evacuating.containsKey(id); }

    void resynchronize(ServerPlayer player) {
        if (!manager.observers().observing(player.getUUID()) || !manager.isActiveMatchLevel(player.level())) return;
        manager.tabs.send(player);
        ObserverTrackingRefresher.refreshViewer(player);
        if (manager.session().host() instanceof MinecraftMatchHost host) {
            host.viewPublisher().forgetObserver(player.getUUID());
            host.viewPublisher().publishObservers(List.of(player));
        }
    }

    private void changed() {
        // Revoke stale routes synchronously before any fallible client publication.
        manager.voice.publishModeration();
        manager.refreshObserverVoice();
        synchronizationPending = true;
        synchronize();
    }

    private void synchronize() {
        try {
            for (var entry : List.copyOf(endedViews.entrySet())) {
                var player = manager.server.getPlayerList().getPlayer(entry.getKey());
                if (player != null) ServerPlayNetworking.send(player, new SessionEndedPayload(entry.getValue().value()));
                endedViews.remove(entry.getKey());
            }
            manager.tabs.publish(true);
            if (manager.startup.activeMatch != null)
                for (var viewer : List.copyOf(manager.startup.activeMatch.runtimeMap().level().players()))
                    ObserverTrackingRefresher.refreshViewer(viewer);
            synchronizationPending = false;
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Observer presentation synchronization will retry", failure);
        }
    }
}
