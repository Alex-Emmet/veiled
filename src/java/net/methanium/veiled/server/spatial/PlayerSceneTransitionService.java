package net.methanium.veiled.server.spatial;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
import net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.validation.MapWorldValidator;
import net.methanium.veiled.mixin.persistence.PlayerListDataAccess;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.connection.PlayerSafetyPolicy;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.methanium.veiled.server.runtime.InventoryPolicy;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class PlayerSceneTransitionService {
    private record Transfer(ServerPlayer player, long retryAt, boolean placed, boolean failureReported) {}

    private final MinecraftServer server;
    private final PublicLobbyCoordinator lobby;
    private final PlayerSpatialContexts contexts;
    private final Consumer<ServerPlayer> hostedPlacement;
    private final LinkedHashMap<UUID, Transfer> pending = new LinkedHashMap<>();
    private boolean stopping;

    public PlayerSceneTransitionService(MinecraftServer server, PublicLobbyCoordinator lobby,
            PlayerSpatialContexts contexts, Consumer<ServerPlayer> hostedPlacement) {
        this.server = server;
        this.lobby = lobby;
        this.contexts = contexts;
        this.hostedPlacement = hostedPlacement;
    }

    public void requestLobby(ServerPlayer player) {
        requireServerThread();
        if (stopping || !current(player)) return;
        var transfer = new Transfer(player, server.getTickCount(), false, false);
        pending.put(player.getUUID(), transfer);
        try {
            leaveMembership(player);
        } catch (RuntimeException error) {
            retainFailure(transfer, error);
        }
    }

    public void enterLobby(ServerPlayer player) {
        requireServerThread();
        if (hostedPlacement != null) {
            hostedPlacement.accept(player);
            return;
        }
        var transfer = new Transfer(player, server.getTickCount(), false, false);
        if (!stopping) pending.put(player.getUUID(), transfer);
        try {
            attempt(transfer);
        } catch (RuntimeException error) {
            retainFailure(transfer, error);
            throw error;
        }
    }

    private void attempt(Transfer transfer) {
        var player = transfer.player();
        if (!transfer.placed()) place(player);
        var runtime = stopping ? null : lobby.readyLobby().orElse(null);
        if (runtime != null) {
            var map = runtime.release().definition();
            var id = runtime.prepared().acoustics().contextId();
            runtime.admit(player);
            contexts.attach(player, new SpatialContextView(id, SpatialContextKind.PUBLIC_LOBBY,
                player.level().dimension().identifier().toString(), map.id(), map.revision(), map.artifactRevision()));
            VoiceRoutingRegistry.forServer(server).attach(player, player.getUUID(), id,
                SpatialVoiceSnapshot.Status.ACTIVE, SpatialVoiceSnapshot.Role.PARTICIPANT);
            finish(transfer);
        } else if (!lobby.enabled()) {
            VoiceRoutingRegistry.forServer(server).unmanaged(player);
            finish(transfer);
        } else if (!stopping) {
            if (pending.get(player.getUUID()) == transfer) {
                pending.put(player.getUUID(), new Transfer(player, server.getTickCount(), true, transfer.failureReported()));
            }
        }
    }

    private void place(ServerPlayer player) {
        leaveMembership(player);
        player.closeContainer();
        player.stopRiding();
        InventoryPolicy.clear(player);
        PlayerSafetyPolicy.enforce(player);
        player.setGameMode(GameType.ADVENTURE);
        player.setInvisible(false);
        player.setGlowingTag(false);
        var destination = lobby.currentDestination();
        if (lobby.enabled()) MapWorldValidator.requireSafeStanding(destination.level(), destination.position());
        MinecraftPlayerAdapter.teleport(player, destination.level(), destination.position());
        if (player.level() != destination.level()
                || !destination.position().target().contains(player.getX(), player.getY(), player.getZ())) {
            throw new IllegalStateException("Lobby placement did not reach the permanent destination");
        }
        if (lobby.enabled()) {
            MapWorldValidator.requireSafeStanding(destination.level(), new PositionRegion(player.getX(),
                player.getY(), player.getZ(), player.getYRot(), player.getXRot(), .3));
        }
    }

    public void leave(ServerPlayer player) {
        requireServerThread();
        disconnect(player);
        leaveMembership(player);
    }

    private void leaveMembership(ServerPlayer player) {
        VoiceRoutingRegistry.forServer(server).transitioning(player);
        lobby.readyLobby().ifPresent(runtime -> runtime.forget(player));
        var manager = net.methanium.veiled.server.ServerRuntime.find(server);
        if (manager != null) manager.tutorials().disconnect(player);
        contexts.clear(player);
    }

    private void retainFailure(Transfer transfer, RuntimeException failure) {
        var player = transfer.player();
        if (!stopping && finish(transfer)) {
            pending.put(player.getUUID(), new Transfer(player, server.getTickCount() + 20L, false, true));
        }
        try {
            leaveMembership(player);
        } catch (RuntimeException cleanup) {
            failure.addSuppressed(cleanup);
        }
        if (!transfer.failureReported()) Veiled.LOGGER.warn("Lobby placement failed for {}", player.getUUID(), failure);
    }

    public void tick() {
        if (stopping || pending.isEmpty()) return;
        var limits = lobby.placementLimits();
        long started = System.nanoTime();
        int attempted = 0;
        for (var transfer : List.copyOf(pending.values())) {
            if (attempted >= limits.participantsPerTick() || System.nanoTime() - started >= limits.participantNanosPerTick()) break;
            var player = transfer.player();
            if (!current(player)) {
                finish(transfer);
                continue;
            }
            if (server.getTickCount() < transfer.retryAt()) continue;
            if (transfer.placed() && lobby.readyLobby().isEmpty()) continue;
            attempted++;
            var destination = lobby.currentDestination();
            Transfer due = transfer;
            if (transfer.placed() && (player.level() != destination.level()
                    || !destination.position().target().contains(player.getX(), player.getY(), player.getZ()))) {
                due = new Transfer(player, transfer.retryAt(), false, transfer.failureReported());
                if (pending.get(player.getUUID()) != transfer) continue;
                pending.put(player.getUUID(), due);
            }
            try {
                attempt(due);
            } catch (RuntimeException failure) {
                retainFailure(due, failure);
            }
        }
    }

    public void stopTransfers() {
        requireServerThread();
        stopping = true;
        pending.clear();
    }

    public void evacuateRuntimes() {
        RuntimeException failure = null;
        for (var player : List.copyOf(server.getPlayerList().getPlayers())) {
            if (!RuntimeDimensionIds.isRuntime(player.level())) continue;
            try {
                enterLobby(player);
                if (RuntimeDimensionIds.isRuntime(player.level())) throw new IllegalStateException("Player remains in a disposable level");
                ((PlayerListDataAccess) server.getPlayerList()).veiled$playerDataStorage().save(player);
            } catch (RuntimeException failed) {
                if (failure == null) failure = failed;
                else failure.addSuppressed(failed);
            }
        }
        if (failure != null) throw failure;
    }

    public void disconnect(ServerPlayer player) {
        pending.computeIfPresent(player.getUUID(), (id, transfer) -> transfer.player() == player ? null : transfer);
    }

    private boolean finish(Transfer transfer) {
        var id = transfer.player().getUUID();
        if (pending.get(id) != transfer) return false;
        pending.remove(id);
        return true;
    }

    public boolean hasPendingPlacement(ServerPlayer player) {
        var transfer = pending.get(player.getUUID());
        return transfer != null && transfer.player() == player;
    }

    public boolean inRecovery(ServerPlayer player) {
        var transfer = pending.get(player.getUUID());
        return transfer != null && transfer.player() == player && transfer.placed()
            && player.level() == lobby.recoveryLocation().level();
    }

    private boolean current(ServerPlayer player) {
        return !player.isRemoved() && server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Scene transitions require the server thread");
    }
}
