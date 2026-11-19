package net.methanium.veiled.server.spatial;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.server.*;
import net.methanium.veiled.server.lobby.*;
import net.methanium.veiled.spatial.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class PlayerSceneTransitionService {
    private final MinecraftServer server;
    private final PublicLobbyCoordinator lobby;
    private final PlayerSpatialContexts contexts;
    private final java.util.function.Consumer<ServerPlayer> hostedPlacement;
    private final java.util.Set<ServerPlayer> recoveryOccupants = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    public PlayerSceneTransitionService(MinecraftServer server, PublicLobbyCoordinator lobby, PlayerSpatialContexts contexts,
            java.util.function.Consumer<ServerPlayer> hostedPlacement) {
        this.server = server; this.lobby = lobby; this.contexts = contexts;
        this.hostedPlacement = hostedPlacement;
    }
    public void enterLobby(ServerPlayer player) {
        if (!server.isSameThread()) throw new IllegalStateException("Scene transitions require the server thread");
        if (hostedPlacement != null) { hostedPlacement.accept(player); return; }
        var voice = VoiceRoutingRegistry.forServer(server);
        leave(player);
        InventoryPolicy.clear(player);
        PlayerSafetyPolicy.enforce(player);
        player.setGameMode(GameType.ADVENTURE);
        player.setInvisible(false); player.setGlowingTag(false);
        var destination = lobby.currentDestination();
        player.stopRiding();
        MinecraftPlayerAdapter.teleport(player, destination.level(), destination.position());
        if (player.level() != destination.level() || !destination.position().target().contains(player.getX(), player.getY(), player.getZ()))
            throw new IllegalStateException("Lobby teleport failed; player remains voice quarantined");
        if (lobby.enabled()) net.methanium.veiled.map.validation.MapWorldValidator.requireSafeStanding(destination.level(),
            new net.methanium.veiled.map.model.position.PositionRegion(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(), .3));
        var runtime = lobby.readyLobby().orElse(null);
        if (runtime != null) {
            runtime.admit(player);
            var map = runtime.release().definition();
            var id = runtime.prepared().acoustics().contextId();
            voice.attach(player, player.getUUID(), id, net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Status.ACTIVE,
                net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Role.PARTICIPANT);
            contexts.attach(player, new SpatialContextView(id, SpatialContextKind.PUBLIC_LOBBY,
                player.level().dimension().identifier().toString(), map.id(), map.revision(), map.artifactRevision()));
        } else if (!lobby.enabled()) voice.unmanaged(player);
        else recoveryOccupants.add(player);
    }
    public void leave(ServerPlayer player) {
        recoveryOccupants.remove(player);
        VoiceRoutingRegistry.forServer(server).transitioning(player);
        contexts.clear(player);
        lobby.readyLobby().ifPresent(runtime -> runtime.forget(player));
    }
    public void tick() {
        if (lobby.readyLobby().isEmpty()) return;
        for (var player : java.util.List.copyOf(recoveryOccupants)) {
            if (server.getPlayerList().getPlayer(player.getUUID()) != player || player.level() != lobby.recoveryLocation().level()) {
                recoveryOccupants.remove(player);
                continue;
            }
            enterLobby(player);
        }
    }
    public void evacuateRuntimes() {
        RuntimeException failure = null;
        for (var player : java.util.List.copyOf(server.getPlayerList().getPlayers())) {
            if (!net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds.isRuntime((net.minecraft.server.level.ServerLevel) player.level())) continue;
            try {
                enterLobby(player);
                ((net.methanium.veiled.mixin.persistence.PlayerListDataAccess) server.getPlayerList()).veiled$playerDataStorage().save(player);
            } catch (RuntimeException failed) {
                if (failure == null) failure = failed;
                else failure.addSuppressed(failed);
            }
        }
        if (failure != null) throw failure;
    }
    public void disconnect(ServerPlayer player) { recoveryOccupants.remove(player); }
}
