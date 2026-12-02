package net.methanium.veiled.network.receiver.setup;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess;
import net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserRequest;
import net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserRequest.Action;
import net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserResult;
import net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserResult.CheckedHost;
import net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserResult.Status;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.connection.network.AdmissionDecision;
import net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic;
import net.methanium.veiled.server.lobby.LobbyReleaseAdministration.HostInspection;
import net.methanium.veiled.server.lobby.LobbyReleaseBrowserProjector;
import net.methanium.veiled.server.lobby.selection.LobbySelectionChange;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.server.level.ServerPlayer;

final class LobbyReleaseBrowserNetworking {
    private LobbyReleaseBrowserNetworking() {}

    static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(LobbyReleaseBrowserRequest.TYPE, LobbyReleaseBrowserRequest.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LobbyReleaseBrowserResult.TYPE, LobbyReleaseBrowserResult.CODEC);
    }

    static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(LobbyReleaseBrowserRequest.TYPE, LobbyReleaseBrowserNetworking::receive);
    }

    private static void receive(LobbyReleaseBrowserRequest request, ServerPlayNetworking.Context context) {
        var server = context.server();
        var player = context.player();
        var manager = ServerRuntime.get(server);
        var network = manager.participantNetwork();
        var traffic = request.action() == Action.PAGE || request.action() == Action.INSPECT ? Traffic.READ : Traffic.PRIVATE;
        var admission = network.tryAdmit(server, player, traffic);
        if (admission instanceof AdmissionDecision.Deferred) {
            if (network.admitFeedback(server, player)) send(player, request, Status.BUSY, null);
            return;
        }
        if (!(admission instanceof AdmissionDecision.Admitted)) return;
        if (!allowed(manager, player, request)) {
            send(player, request, Status.FORBIDDEN, null);
            return;
        }

        var releases = manager.lobbyReleaseAdministration();
        if (request.action() == Action.PAGE && (releases.hasObservedSelection() || releases.storageBusy())) {
            send(player, request, Status.PAGE, manager);
            return;
        }

        var identity = request.identity().orElse(null);
        var inventory = releases.inventory();
        if ((request.action().requiresRelease() || request.action() == Action.REBUILD || request.action() == Action.RECONCILE_RETIREMENT)
                && inventory.generation() != request.inventoryGeneration()
                || request.action() != Action.PAGE && request.action() != Action.INSPECT && request.action() != Action.REBUILD && request.action() != Action.RETIRE
                    && request.action() != Action.RECONCILE_RETIREMENT && request.selectionRevision() != releases.selectionRevision()
                || identity != null && inventory.entries().stream().noneMatch(entry -> entry.identity() != null
                    && entry.identity().releaseId().equals(identity.releaseId())
                    && entry.identity().releaseManifestSha256().equals(identity.digest()))) {
            send(player, request, Status.STALE, manager);
            return;
        }
        if ((request.action() == Action.DISABLE || request.action() == Action.CLEAR) && releases.requiresOfflineDecommission()) {
            send(player, request, Status.OFFLINE_DECOMMISSION_REQUIRED, manager);
            return;
        }

        var selection = releases.selectionStatus();
        if (releases.storageBusy() || selection.busy() || request.action() != Action.PAGE && request.action() != Action.INSPECT
                && request.action() != Action.REBUILD && !manager.isWaitingOperational()) {
            send(player, request, Status.BUSY, manager);
            return;
        }

        var connection = ((HostingCommonConnectionAccess) player.connection).veiled$connection();
        try {
            CompletableFuture<?> work = switch (request.action()) {
                case PAGE -> releases.observeSelection();
                case INSPECT -> releases.inspectRelease(identity.releaseId(), identity.digest());
                case SELECT -> releases.changeSelection(new LobbySelectionChange.Select(identity.releaseId(), Optional.of(identity.digest())));
                case RETIRE -> releases.retire(identity.releaseId(), identity.digest(), request.inventoryGeneration());
                case REBUILD -> releases.rebuildInventory().thenComposeAsync(snapshot -> releases.observeSelection(), server);
                case DISABLE -> releases.changeSelection(new LobbySelectionChange.Disable());
                case CLEAR -> releases.changeSelection(new LobbySelectionChange.ClearTarget());
                case STABILITY -> releases.changeSelection(new LobbySelectionChange.UpdateStability(request.stabilityMillis()));
                case RECONCILE_SELECTION -> releases.reconcileSelection(request.operationId().orElseThrow());
                case RECONCILE_RETIREMENT -> releases.reconcileRetirement(request.operationId().orElseThrow());
            };
            work.whenCompleteAsync((value, failure) -> {
                var current = server.getPlayerList().getPlayer(player.getUUID());
                boolean mayReply = current != null && connection.isConnected()
                    && ((HostingCommonConnectionAccess) current.connection).veiled$connection() == connection
                    && allowed(manager, current, request);
                if (failure != null) {
                    fail(mayReply ? current : null, request, manager, failure);
                    return;
                }

                if (value instanceof DurableWriteResult.NotCommitted<?> rejected) {
                    fail(mayReply ? current : null, request, manager, rejected.cause());
                    return;
                }

                if (value instanceof DurableWriteResult.Unresolved<?> unresolved) {
                    var operation = unresolved.attempt().operationId();
                    Veiled.LOGGER.warn("Lobby release browser {} requires reconciliation for {}", request.action(), operation, unresolved.cause());
                    if (mayReply) send(current, request, Status.UNRESOLVED, manager, Optional.of(operation));
                    return;
                }

                if (!mayReply) return;
                if (request.action() == Action.INSPECT && releases.inventory().generation() != request.inventoryGeneration()) {
                    send(current, request, Status.STALE, manager);
                } else if (value instanceof HostInspection inspection) {
                    var host = inspection.host();
                    var checked = new CheckedHost(host.mapCompatibility().minecraftVersion(), host.adapterContract(),
                        host.primaryStem(), host.minY(), host.height());
                    send(current, request, inspection.compatible() ? Status.VERIFIED_COMPATIBLE : Status.VERIFIED_INCOMPATIBLE,
                        manager, Optional.empty(), Optional.of(checked));
                } else {
                    send(current, request, request.action() == Action.PAGE ? Status.PAGE : Status.COMMITTED, manager);
                }
            }, server);
        } catch (RuntimeException failure) {
            fail(player, request, manager, failure);
        }
    }

    private static boolean allowed(GameManager manager, ServerPlayer player, LobbyReleaseBrowserRequest request) {
        return manager.roomPresence().lobbyAdministration().roomEpoch().equals(request.roomEpoch())
            && VeiledPermissions.canAdminister(player.createCommandSourceStack())
            && net.methanium.veiled.server.hosting.HostedServerContexts.get(player.level().getServer()) == null;
    }

    private static void fail(ServerPlayer player, LobbyReleaseBrowserRequest request, GameManager manager, Throwable failure) {
        UUID incident = UUID.randomUUID();
        Veiled.LOGGER.warn("Lobby release browser {} failed, release {}, inventory generation {}, selection revision {}, incident {}",
            request.action(), request.identity().orElse(null), request.inventoryGeneration(), request.selectionRevision(), incident, failure);
        if (player != null) send(player, request, Status.FAILED, manager, Optional.of(incident));
    }

    private static void send(ServerPlayer player, LobbyReleaseBrowserRequest request, Status status, GameManager manager) {
        send(player, request, status, manager, Optional.empty());
    }

    private static void send(ServerPlayer player, LobbyReleaseBrowserRequest request, Status status, GameManager manager,
            Optional<UUID> incident) {
        send(player, request, status, manager, incident, Optional.empty());
    }

    private static void send(ServerPlayer player, LobbyReleaseBrowserRequest request, Status status, GameManager manager,
            Optional<UUID> incident, Optional<CheckedHost> checkedHost) {
        if (!ServerPlayNetworking.canSend(player, LobbyReleaseBrowserResult.TYPE)) return;
        var page = Optional.ofNullable(manager).map(value -> LobbyReleaseBrowserProjector.view(
            value.lobbyReleaseAdministration(), value.publicLobby().lifecycleStatus(), request.page(), value.isWaitingOperational()));
        ServerPlayNetworking.send(player, new LobbyReleaseBrowserResult(request.roomEpoch(), request.requestId(), status, page, incident, checkedHost));
    }
}
