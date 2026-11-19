package net.methanium.veiled.server.observer;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.network.payload.match.SessionEndedPayload;
import net.methanium.veiled.server.audience.MatchAudienceService;
import net.methanium.veiled.server.audience.ObserverAccessPolicy;
import net.minecraft.server.MinecraftServer;
import net.methanium.veiled.server.audience.ObserverEntry;
import net.methanium.veiled.server.audience.ObserverMode;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.methanium.veiled.server.runtime.InventoryPolicy;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.observer.ObserverPortalCollisionPolicy;
import net.methanium.veiled.server.observer.ObserverTrackingRefresher;
import net.methanium.veiled.server.connection.PlayerSafetyPolicy;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class ObserverCoordinator {
    public record EvacuationStatus(UUID playerId, MatchId matchId, String dimension, boolean online) {}

    private final MinecraftServer server;
    private final MatchAudienceService observers;
    private final ObserverPresentation presentation;
    private final ObserverAdmissionAccess admission;
    private final ObserverTransitions transitions;
    private final ObserverToolkitService toolkit;
    private final Runnable publishModeration;
    private final Runnable refreshObserverVoice;
    // Privileges are revoked immediately; failed physical evacuation still owns its runtime.
    private final Map<UUID, MatchId> evacuating = new HashMap<>();
    private final Map<UUID, MatchId> endedViews = new HashMap<>();
    private boolean synchronizationPending;

    public ObserverCoordinator(MinecraftServer server, MatchAudienceService observers, ObserverPresentation presentation,
            ObserverAdmissionAccess admission, ObserverTransitions transitions, ObserverToolkitService toolkit,
            Runnable publishModeration, Runnable refreshObserverVoice) {
        this.server = server;
        this.observers = observers;
        this.presentation = presentation;
        this.admission = admission;
        this.transitions = transitions;
        this.toolkit = toolkit;
        this.publishModeration = publishModeration;
        this.refreshObserverVoice = refreshObserverVoice;
    }

    public ObserverToolkitService toolkit() { return toolkit; }

    private net.methanium.veiled.game.session.state.GameSession session() {
        var active = admission.activeMatch();
        return active == null ? null : active.session();
    }

    private boolean isActiveMatchLevel(net.minecraft.world.level.Level level) {
        var active = admission.activeMatch();
        return active != null && active.level() == level;
    }

    public void observe(ServerPlayer player, ObserverMode mode) {
        admission.requireSession();
        ObserverAccessPolicy.validate(session(), player.getUUID(), mode,
            VeiledPermissions.canAdminister(player.createCommandSourceStack()));
        var active = admission.activeMatch();
        toolkit.retry();
        UUID id = player.getUUID();
        if (admission.hasWorkspace(id) || evacuating.containsKey(id))
            throw new IllegalStateException("Leave the current workspace before observing");
        var previous = observers.find(id).orElse(null);
        if (previous != null && !previous.matchId().equals(active.session().matchId()))
            throw new IllegalStateException("Stale observer association");
        ServerLevel destination = active.level();
        if (previous != null && previous.mode() == mode && player.level() == destination) {
            toolkit.reconcile(player, active.session(), previous);
            resynchronize(player);
            return;
        }
        var spawn = active.spawn();
        if (spawn == null) throw new IllegalStateException("Observer destination is unavailable");
        presentation.prepareVisibility(id);
        transitions.leaveScene(player);
        transitions.beginWaitingPlacement(id);
        ObserverPortalCollisionPolicy.clear(player);
        try {
            if (previous != null) {
                observers.remove(id);
                clearPresentation(player, previous.matchId());
                changed();
                toolkit.retire(id);
            }
            applyState(player, mode);
            if (previous == null || player.level() != destination) {
                player.stopRiding();
                MinecraftPlayerAdapter.teleport(player, destination, spawn);
                if (player.level() != destination) throw new IllegalStateException("Observer teleport failed");
            }
            observers.register(new ObserverEntry(id, active.session().matchId(), mode, UUID.randomUUID()),
                active.session().outcome() == null && !active.session().historySealed()
                    && active.session().phase() != net.methanium.veiled.game.session.state.MatchPhase.GAME_END);
            toolkit.reconcile(player, active.session(), observers.find(id).orElseThrow());
            transitions.observerActivated(player);
            endedViews.remove(id);
            if (active.session().host() instanceof MinecraftMatchHost host)
                host.viewPublisher().forgetObserver(id);
            evacuating.remove(id);
        } catch (RuntimeException failure) {
            observers.remove(id);
            forgetReference(id);
            evacuating.put(id, active.session().matchId());
            try { toolkit.retire(id); } catch (RuntimeException recovery) { failure.addSuppressed(recovery); }
            try { evacuate(player); } catch (RuntimeException recovery) { failure.addSuppressed(recovery); }
            throw failure;
        } finally {
            if (!evacuating.containsKey(id)) presentation.finishVisibilityPreparation(id);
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

    public void leave(ServerPlayer player) {
        ObserverPortalCollisionPolicy.clear(player);
        var entry = observers.find(player.getUUID()).orElse(null);
        if (entry == null && !evacuating.containsKey(player.getUUID())) return;
        if (entry != null) {
            evacuating.put(player.getUUID(), entry.matchId());
            presentation.prepareVisibility(player.getUUID());
            observers.remove(player.getUUID());
            try { clearPresentation(player, entry.matchId()); }
            finally {
                changed();
                toolkit.retire(player.getUUID());
            }
        }
        changed();
        try { evacuate(player); } finally { changed(); }
    }

    private void forgetReference(UUID id) {
        if (session() != null && session().host() instanceof MinecraftMatchHost host)
            host.viewPublisher().observerViews().forget(id);
    }

    private void clearPresentation(ServerPlayer player, MatchId match) {
        if (session() != null && session().host() instanceof MinecraftMatchHost host)
            host.viewPublisher().forgetObserver(player.getUUID());
        endedViews.put(player.getUUID(), match);
    }

    private void evacuate(ServerPlayer player) {
        transitions.prepareWaitingPlayer(player);
        evacuating.remove(player.getUUID());
        presentation.finishVisibilityPreparation(player.getUUID());
    }

    public void disconnected(ServerPlayer player) {
        ObserverPortalCollisionPolicy.clear(player);
        observers.remove(player.getUUID());
        forgetReference(player.getUUID());
        changed();
        try { toolkit.retire(player.getUUID()); }
        catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Observer toolkit retirement will retry", failure); }
        evacuating.remove(player.getUUID());
        endedViews.remove(player.getUUID());
        presentation.finishVisibilityPreparation(player.getUUID());
        changed();
    }

    public void evacuateMatch(MatchId match) {
        RuntimeException failure = null;
        for (var entry : observers.entries()) {
            if (!entry.matchId().equals(match)) continue;
            observers.remove(entry.playerId());
            forgetReference(entry.playerId());
            evacuating.put(entry.playerId(), match);
            presentation.prepareVisibility(entry.playerId());
            var player = server.getPlayerList().getPlayer(entry.playerId());
            if (player != null) {
                try { clearPresentation(player, match); }
                catch (RuntimeException exception) { failure = appendFailure(failure, exception); }
            }
            try { toolkit.retire(entry.playerId()); }
            catch (RuntimeException exception) { failure = appendFailure(failure, exception); }
        }
        changed();
        for (var entry : List.copyOf(evacuating.entrySet())) {
            if (!entry.getValue().equals(match)) continue;
            var player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null) { evacuating.remove(entry.getKey()); presentation.finishVisibilityPreparation(entry.getKey()); continue; }
            try { evacuate(player); }
            catch (RuntimeException exception) {
                net.methanium.veiled.Veiled.LOGGER.warn("Observer evacuation failed for match {}, player {}, dimension {}",
                    match, player.getUUID(), player.level().dimension().identifier(), exception);
                failure = appendFailure(failure, exception);
            }
        }
        changed();
        toolkit.retry();
        if (failure != null) throw failure;
        if (toolkit.pendingForMatch(match)) throw new IllegalStateException("Observer toolkit retirement remains pending");
        if (evacuating.containsValue(match)) throw new IllegalStateException("Observer evacuation remains pending");
    }

    public List<EvacuationStatus> pendingEvacuations() {
        return evacuating.entrySet().stream().map(entry -> {
            var player = server.getPlayerList().getPlayer(entry.getKey());
            return new EvacuationStatus(entry.getKey(), entry.getValue(),
                player == null ? "" : player.level().dimension().identifier().toString(), player != null);
        }).toList();
    }

    public List<ServerPlayer> players(ObserverMode mode) {
        var session = session();
        if (session == null || session.finished()) return List.of();
        return observers.entries().stream()
            .filter(entry -> entry.mode() == mode && entry.matchId().equals(session.matchId()))
            .map(entry -> server.getPlayerList().getPlayer(entry.playerId()))
            .filter(java.util.Objects::nonNull)
            .filter(player -> isActiveMatchLevel(player.level())).toList();
    }

    public void tick() {
        toolkit.retry();
        for (var entry : observers.entries()) {
            var player = server.getPlayerList().getPlayer(entry.playerId());
            if (player == null) {
                observers.remove(entry.playerId());
                changed();
                try { toolkit.retire(entry.playerId()); }
                catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Observer toolkit retirement will retry", failure); }
                continue;
            }
            if (session() == null || session().finished() || !session().matchId().equals(entry.matchId())
                    || !isActiveMatchLevel(player.level())) {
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
            var player = server.getPlayerList().getPlayer(id);
            if (player == null) { evacuating.remove(id); presentation.finishVisibilityPreparation(id); continue; }
            try { evacuate(player); changed(); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.debug("Observer evacuation pending", failure); }
        }
        if (synchronizationPending) synchronize();
        try {
            presentation.publishTabs(false);
            if (session() != null && session().host() instanceof MinecraftMatchHost host) {
                var players = new java.util.ArrayList<>(players(ObserverMode.NORMAL));
                players.addAll(players(ObserverMode.ADMIN));
                host.viewPublisher().publishObservers(players);
            }
        } catch (RuntimeException failure) {
            synchronizationPending = true;
            net.methanium.veiled.Veiled.LOGGER.debug("Observer snapshot publication will retry", failure);
        }
    }

    public boolean pendingEvacuation(UUID id) { return evacuating.containsKey(id); }

    public void resynchronize(ServerPlayer player) {
        if (!observers.observing(player.getUUID()) || !isActiveMatchLevel(player.level())) return;
        presentation.sendTabs(player);
        ObserverTrackingRefresher.refreshViewer(player);
        if (session().host() instanceof MinecraftMatchHost host) {
            host.viewPublisher().refreshObserver(player.getUUID());
            host.viewPublisher().publishObservers(List.of(player));
        }
    }

    private void changed() {
        // Revoke stale routes synchronously before any fallible client publication.
        publishModeration.run();
        refreshObserverVoice.run();
        synchronizationPending = true;
        synchronize();
    }

    private void synchronize() {
        try {
            for (var entry : List.copyOf(endedViews.entrySet())) {
                var player = server.getPlayerList().getPlayer(entry.getKey());
                if (player != null) ServerPlayNetworking.send(player, new SessionEndedPayload(entry.getValue().value()));
                endedViews.remove(entry.getKey());
            }
            presentation.publishTabs(true);
            if (admission.activeMatch() != null)
                for (var viewer : List.copyOf(admission.activeMatch().level().players()))
                    ObserverTrackingRefresher.refreshViewer(viewer);
            synchronizationPending = false;
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Observer presentation synchronization will retry", failure);
        }
    }
    private static RuntimeException appendFailure(RuntimeException current, RuntimeException next) {
        if (current == null) return next;
        current.addSuppressed(next);
        return current;
    }
}
