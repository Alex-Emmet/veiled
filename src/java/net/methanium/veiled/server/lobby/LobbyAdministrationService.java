package net.methanium.veiled.server.lobby;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess;
import net.methanium.veiled.network.payload.setup.room.LobbyActionPayload;
import net.methanium.veiled.network.payload.setup.room.LobbyActionResultPayload;
import net.methanium.veiled.network.payload.setup.room.LobbyActionResultPayload.Status;
import net.methanium.veiled.network.view.setup.room.LobbyActionToken;
import net.methanium.veiled.network.view.setup.room.LobbyAdminAction;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class LobbyAdministrationService {
    private static final int MAX_RECEIPTS = 512;

    interface RecoveryActions {
        LobbyStatus lifecycleStatus();
        UUID installationId();
        boolean canRetryPreparation();
        boolean canRecheckPreparation();
        boolean canReconcileFinalization();
        boolean retryPreparation(long generation);
        boolean recheckPreparation(long generation);
        boolean requestReconciliation(UUID installation);
        PublicLobbyCoordinator.FinalizationStatus finalizationStatus();
    }

    public record Assessment(LobbyActionToken token, Set<LobbyAdminAction> actions) {}
    private record Eligibility(UUID installation, long retryGeneration, Set<LobbyAdminAction> actions) {}
    private record Operation(UUID actor, Connection connection, UUID id) {
        @Override public boolean equals(Object other) {
            return other instanceof Operation value && actor.equals(value.actor)
                && connection == value.connection && id.equals(value.id);
        }

        @Override public int hashCode() {
            return 31 * (31 * actor.hashCode() + System.identityHashCode(connection)) + id.hashCode();
        }
    }

    private final MinecraftServer server;
    private final RecoveryActions lobby;
    private final UUID roomEpoch;
    private final BooleanSupplier stopping;
    private final Map<Operation, LobbyActionPayload> accepted = new HashMap<>();
    private final Map<Connection, Integer> nextRequestTick = new java.util.IdentityHashMap<>();
    private Eligibility eligibility;
    private long revision;

    public LobbyAdministrationService(MinecraftServer server, PublicLobbyCoordinator lobby, UUID roomEpoch, BooleanSupplier stopping) {
        this(server, (RecoveryActions) lobby, roomEpoch, stopping);
    }

    LobbyAdministrationService(MinecraftServer server, RecoveryActions lobby, UUID roomEpoch, BooleanSupplier stopping) {
        this.server = server;
        this.lobby = lobby;
        this.roomEpoch = roomEpoch;
        this.stopping = stopping;
    }

    public UUID roomEpoch() { return roomEpoch; }

    int pendingReceipts() { return accepted.size(); }

    public Assessment assess() {
        requireServerThread();
        var status = lobby.lifecycleStatus();
        var installation = lobby.installationId();
        var actions = EnumSet.noneOf(LobbyAdminAction.class);
        if (!stopping.getAsBoolean() && installation != null) {
            if (lobby.canRetryPreparation()) actions.add(LobbyAdminAction.RETRY_PREPARATION);
            if (lobby.canRecheckPreparation()) actions.add(LobbyAdminAction.RECHECK_PREPARATION);
            if (lobby.canReconcileFinalization()) actions.add(LobbyAdminAction.RECONCILE_FINALIZATION);
        }
        var current = new Eligibility(installation, (actions.contains(LobbyAdminAction.RETRY_PREPARATION) || actions.contains(LobbyAdminAction.RECHECK_PREPARATION)) ? status.generation() : -1,
            Set.copyOf(actions));
        if (!current.equals(eligibility)) {
            eligibility = current;
            revision++;
        }
        var token = installation == null ? null : new LobbyActionToken(roomEpoch, installation, status.generation(), revision);
        return new Assessment(token, current.actions());
    }

    public LobbyActionResultPayload execute(ServerPlayer player, LobbyActionPayload request) {
        requireServerThread();
        if (!current(player)) return null;
        int tick = server.getTickCount();
        if (tick < nextRequestTick.getOrDefault(connection(player), tick)) return null;
        nextRequestTick.put(connection(player), tick + 5);
        var source = player.createCommandSourceStack();
        var status = VeiledPermissions.canAdminister(source) ? executeAuthorized(player, request) : Status.FORBIDDEN;
        return new LobbyActionResultPayload(request.operationId(), request.expected().roomEpoch(), status);
    }

    public Status execute(CommandSourceStack source, LobbyAdminAction action, LobbyActionToken expected) {
        requireServerThread();
        var actor = source.getPlayer();
        if (!VeiledPermissions.canAdminister(source) || actor != null && !current(actor)) return Status.FORBIDDEN;
        return schedule(action, expected == null ? assess().token() : expected);
    }

    public void disconnected(UUID player) {
        requireServerThread();
        pruneObsoleteReceipts();
    }

    public void acknowledge(ServerPlayer player, LobbyActionResultPayload.Acknowledge request) {
        requireServerThread();
        if (roomEpoch.equals(request.roomEpoch()) && current(player)) {
            accepted.remove(new Operation(player.getUUID(), connection(player), request.operationId()));
        }
    }

    private Status executeAuthorized(ServerPlayer player, LobbyActionPayload request) {
        pruneObsoleteReceipts();
        var key = new Operation(player.getUUID(), connection(player), request.operationId());
        var receipt = accepted.get(key);
        if (receipt != null) return receipt.equals(request) ? Status.ACCEPTED : Status.STALE_CONTEXT;
        if (accepted.size() >= MAX_RECEIPTS) return Status.BUSY;
        var status = schedule(request.action(), request.expected());
        if (status == Status.ACCEPTED) accepted.put(key, request);
        return status;
    }

    private Status schedule(LobbyAdminAction action, LobbyActionToken expected) {
        var assessment = assess();
        var current = assessment.token();
        if (stopping.getAsBoolean() || current == null) return Status.UNAVAILABLE;
        if (expected == null || !current.roomEpoch().equals(expected.roomEpoch())
                || !current.installationId().equals(expected.installationId())
                || current.actionRevision() != expected.actionRevision()
                || action != LobbyAdminAction.RECONCILE_FINALIZATION && current.preparationGeneration() != expected.preparationGeneration()) {
            return Status.STALE_CONTEXT;
        }
        if (!assessment.actions().contains(action)) {
            return switch (action) {
                case RETRY_PREPARATION, RECHECK_PREPARATION -> switch (lobby.lifecycleStatus().lifecycle()) {
                    case PREPARING, CLEANING -> Status.BUSY;
                    default -> Status.UNAVAILABLE;
                };
                case RECONCILE_FINALIZATION -> lobby.finalizationStatus() == PublicLobbyCoordinator.FinalizationStatus.RUNNING
                    ? Status.BUSY : Status.UNAVAILABLE;
            };
        }

        boolean started = switch (action) {
            case RETRY_PREPARATION -> lobby.retryPreparation(current.preparationGeneration());
            case RECHECK_PREPARATION -> lobby.recheckPreparation(current.preparationGeneration());
            case RECONCILE_FINALIZATION -> lobby.requestReconciliation(current.installationId());
        };
        if (!started) return Status.BUSY;
        revision++;
        return Status.ACCEPTED;
    }

    private void pruneObsoleteReceipts() {
        accepted.keySet().removeIf(operation -> {
            var online = server.getPlayerList().getPlayer(operation.actor());
            return online == null || connection(online) != operation.connection() || !operation.connection().isConnected();
        });
        nextRequestTick.keySet().removeIf(connection -> !connection.isConnected());
    }

    private static Connection connection(ServerPlayer player) {
        return ((HostingCommonConnectionAccess) player.connection).veiled$connection();
    }

    private boolean current(ServerPlayer player) {
        return !player.isRemoved() && server.getPlayerList().getPlayer(player.getUUID()) == player
            && connection(player).isConnected();
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Lobby administration requires the server thread");
    }
}
