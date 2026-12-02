package net.methanium.veiled.server.spatial;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
import net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.validation.MapWorldValidator;
import net.methanium.veiled.mixin.persistence.PlayerListDataAccess;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.connection.PlayerSafetyPolicy;
import net.methanium.veiled.server.lobby.LobbyAvailability;
import net.methanium.veiled.server.lobby.LobbyAvailability.Destination;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.methanium.veiled.server.runtime.InventoryPolicy;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class PlayerSceneTransitionService {
    private record Transfer(ServerPlayer player, long retryAt, boolean failureReported) {}

    private final MinecraftServer server;
    private final PlayerSpatialContexts contexts;
    private final PublicLobbyCoordinator lobby;
    private final Consumer<ServerPlayer> hostedPlacement;
    private final LinkedHashMap<UUID, Transfer> pending = new LinkedHashMap<>();
    private final Map<UUID, ParticipantPlacement> placements = new HashMap<>();
    private boolean stopping;

    public PlayerSceneTransitionService(MinecraftServer server, PublicLobbyCoordinator lobby,
            PlayerSpatialContexts contexts, Consumer<ServerPlayer> hostedPlacement) {
        this.server = Objects.requireNonNull(server);
        this.lobby = Objects.requireNonNull(lobby);
        this.contexts = Objects.requireNonNull(contexts);
        this.hostedPlacement = hostedPlacement;
    }

    public void requestLobby(ServerPlayer player) {
        requireServerThread();
        if (stopping || !current(player)) return;
        var transfer = begin(player);
        try {
            leaveMembership(player);
            attachRecovery(player);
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
        if (!current(player)) return;
        if (stopping) {
            place(player);
            return;
        }
        var transfer = pending.get(player.getUUID());
        if (transfer == null || transfer.player() != player) transfer = begin(player);
        else if (server.getTickCount() < transfer.retryAt()) return;
        try {
            attempt(transfer);
        } catch (RuntimeException error) {
            retainFailure(transfer, error);
            throw error;
        }
    }

    private Transfer begin(ServerPlayer player) {
        var transfer = new Transfer(player, server.getTickCount(), false);
        pending.putLast(player.getUUID(), transfer);
        recordPlacement(player, lobby.availability(), ParticipantPlacement.State.PENDING);
        return transfer;
    }

    private void attempt(Transfer transfer) {
        var player = transfer.player();
        var availability = lobby.availability();
        if (availability.destination() == Destination.UNAVAILABLE) return;

        boolean inRecovery = inRecovery(player);
        if (!inRecovery || availability.destination() == Destination.PUBLIC_LOBBY && !safeStanding(player)) {
            recordPlacement(player, availability, ParticipantPlacement.State.PENDING);
            place(player);
        }

        switch (availability.destination()) {
            case PUBLIC_LOBBY -> {
                var runtime = lobby.readyLobby().orElseThrow();
                runtime.admit(player);
                VoiceRoutingRegistry.forServer(server).attach(player, player.getUUID(),
                    runtime.prepared().acoustics().contextId(), SpatialVoiceSnapshot.Status.ACTIVE,
                    SpatialVoiceSnapshot.Role.PARTICIPANT);
                recordPlacement(player, availability, ParticipantPlacement.State.PLACED);
                finish(transfer);
            }
            case FALLBACK -> {
                VoiceRoutingRegistry.forServer(server).unmanaged(player);
                recordPlacement(player, availability, ParticipantPlacement.State.PLACED);
                finish(transfer);
            }
            case RECOVERY -> {
                attachRecovery(player);
                if (!validRecoveryPose(player)) throw new IllegalStateException("Invalid recovery placement");
                recordPlacement(player, availability, ParticipantPlacement.State.PLACED);
            }
            case UNAVAILABLE -> throw new IllegalStateException("Lobby destination is unavailable");
        }
    }

    private void recordPlacement(ServerPlayer player, LobbyAvailability availability, ParticipantPlacement.State state) {
        placements.put(player.getUUID(), new ParticipantPlacement(player, availability.destination(), availability.generation(), state));
    }

    private void place(ServerPlayer player) {
        leaveMembership(player);
        applyWaitingPolicy(player);
        attachRecovery(player);
        var destination = lobby.currentDestination();
        if (lobby.enabled()) MapWorldValidator.requireSafeStanding(destination.level(), destination.position());
        MinecraftPlayerAdapter.teleport(player, destination.level(), destination.position());
        if (player.level() != destination.level()
                || !destination.position().target().contains(player.getX(), player.getY(), player.getZ())) {
            throw new IllegalStateException("Lobby placement did not reach the permanent destination");
        }
        if (lobby.enabled()) requireSafeStanding(player);
    }

    private static void applyWaitingPolicy(ServerPlayer player) {
        player.closeContainer();
        player.stopRiding();
        InventoryPolicy.clear(player);
        PlayerSafetyPolicy.enforce(player);
        player.setGameMode(GameType.ADVENTURE);
        player.noPhysics = false;
        player.setNoGravity(false);
        player.setInvisible(false);
        player.setGlowingTag(false);
    }

    private static void requireSafeStanding(ServerPlayer player) {
        MapWorldValidator.requireSafeStanding(player.level(), new PositionRegion(player.getX(),
            player.getY(), player.getZ(), player.getYRot(), player.getXRot(), .3));
    }

    private static boolean safeStanding(ServerPlayer player) {
        try {
            requireSafeStanding(player);
            return true;
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            return false;
        }
    }

    private void attachRecovery(ServerPlayer player) {
        var projection = recoveryBoundary(player);
        if (projection == null) return;
        if (player.gameMode.getGameModeForPlayer() != GameType.ADVENTURE || player.noPhysics) {
            applyWaitingPolicy(player);
        } else if (!projection.context().equals(contexts.current(player).context().orElse(null))) {
            player.stopRiding();
            player.setNoGravity(false);
            PlayerSafetyPolicy.enforce(player);
        }
        ServerRuntime.get(server).boundaries().refresh(player);
    }

    public void leave(ServerPlayer player) {
        requireServerThread();
        disconnect(player);
        leaveMembership(player);
    }

    private void leaveMembership(ServerPlayer player) {
        VoiceRoutingRegistry.forServer(server).transitioning(player);
        lobby.readyLobby().ifPresent(runtime -> runtime.forget(player));
        var manager = ServerRuntime.find(server);
        if (manager != null) manager.tutorials().disconnect(player);
        contexts.clear(player);
    }

    private void retainFailure(Transfer transfer, RuntimeException failure) {
        var player = transfer.player();
        if (stopping || !current(player) || pending.get(player.getUUID()) != transfer) return;
        pending.putLast(player.getUUID(), new Transfer(player, server.getTickCount() + 20L, true));
        recordPlacement(player, lobby.availability(), ParticipantPlacement.State.PENDING);
        try {
            leaveMembership(player);
        } catch (RuntimeException cleanup) {
            failure.addSuppressed(cleanup);
        }
        try {
            attachRecovery(player);
        } catch (RuntimeException cleanup) {
            failure.addSuppressed(cleanup);
        }
        if (!transfer.failureReported()) Veiled.LOGGER.warn("Lobby placement failed for {}", player.getUUID(), failure);
    }

    public void tick() {
        if (stopping || pending.isEmpty()) return;
        var limits = lobby.placementLimits();
        long started = System.nanoTime();
        int budget = Math.min(pending.size(), limits.participantsPerTick());
        for (int checked = 0; checked < budget && !pending.isEmpty(); checked++) {
            if (checked != 0 && System.nanoTime() - started >= limits.participantNanosPerTick()) break;
            var transfer = pending.firstEntry().getValue();
            var player = transfer.player();
            if (!current(player)) {
                disconnect(player);
                continue;
            }
            pending.putLast(player.getUUID(), transfer);
            if (server.getTickCount() < transfer.retryAt()) continue;
            try {
                attempt(transfer);
            } catch (RuntimeException failure) {
                retainFailure(transfer, failure);
            }
        }
    }

    public void stopTransfers() {
        requireServerThread();
        stopping = true;
        pending.clear();
        placements.clear();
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
        placements.computeIfPresent(player.getUUID(), (id, placement) -> placement.player() == player ? null : placement);
    }

    public void changedLevel(ServerPlayer player) {
        requireServerThread();
        if (ownsPlacement(player, Destination.FALLBACK)) placements.remove(player.getUUID());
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
        return placed(player, Destination.RECOVERY) && validRecoveryPose(player);
    }

    public boolean isFallbackWaiting(ServerPlayer player) {
        return current(player) && ownsFallbackPlacement(player);
    }

    public boolean ownsFallbackPlacement(ServerPlayer player) {
        return !stopping && !lobby.enabled() && ownsPlacement(player, Destination.FALLBACK)
            && !hasPendingPlacement(player) && player.level() == lobby.recoveryLocation().level();
    }

    public SpatialBoundaryService.Projection recoveryBoundary(ServerPlayer player) {
        var scene = lobby.recoveryScene();
        if (scene == null || stopping || !current(player) || player.level() != scene.projection().level()) return null;
        return hasPendingPlacement(player) || inRecovery(player) ? scene.projection() : null;
    }

    public List<ServerPlayer> recoveryOccupants() {
        return pending.values().stream().map(Transfer::player).filter(player -> recoveryBoundary(player) != null).toList();
    }

    private boolean validRecoveryPose(ServerPlayer player) {
        var scene = lobby.recoveryScene();
        return scene != null && scene.accepts(player);
    }

    private boolean placed(ServerPlayer player, Destination destination) {
        return current(player) && ownsPlacement(player, destination);
    }

    private boolean ownsPlacement(ServerPlayer player, Destination destination) {
        var evidence = placements.get(player.getUUID());
        return evidence != null && evidence.player() == player
            && evidence.destination() == destination && evidence.state() == ParticipantPlacement.State.PLACED;
    }

    private boolean current(ServerPlayer player) {
        return !player.isRemoved() && server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Scene transitions require the server thread");
    }
}
