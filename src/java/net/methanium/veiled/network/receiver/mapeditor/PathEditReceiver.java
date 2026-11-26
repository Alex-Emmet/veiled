package net.methanium.veiled.network.receiver.mapeditor;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletionException;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.authoring.MapEditorAction.PathEdit;
import net.methanium.veiled.map.persistence.PathSourceRepository.*;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol.Ack;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol.Request;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol.Status;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

final class PathEditReceiver {
    private static final int CHANGES_PER_EDIT = 1024;
    private static final Map<MinecraftServer, Set<UUID>> inFlight = Collections.synchronizedMap(new WeakHashMap<>());

    static void receive(MinecraftServer server, ServerPlayer player, Request request) {
        if (!connected(server, player)) return;
        if (!authorized(player)) {
            send(player, Ack.status(request, Status.UNAUTHORIZED));
            return;
        }

        var manager = ServerRuntime.get(server);
        if (!active(manager, player, request)) {
            send(player, Ack.status(request, Status.STALE_SESSION));
            return;
        }

        var head = manager.maps().pathSourceHead(request.mapId()).orElse(null);
        if (head == null) {
            send(player, Ack.status(request, Status.STALE_SESSION));
            return;
        }
        var command = new PathCommand(new Revision(head.mapId(), request.expected()), request.edit().operationId(),
            player.getUUID(), (PathEdit) request.edit().action());

        Set<UUID> active = inFlight.computeIfAbsent(server, ignored -> new HashSet<>());
        UUID actor = player.getUUID();
        if (!active.add(actor)) {
            send(player, Ack.status(request, Status.BUSY));
            return;
        }

        var lookup = manager.maps().pathSourceOutcome(request.mapId(), command);
        if (!lookup.admitted()) {
            active.remove(actor);
            send(player, Ack.status(request, Status.BUSY));
            return;
        }
        lookup.completion().whenCompleteAsync((receipt, failure) -> {
            boolean submitted = false;
            try {
                if (failure == null && receipt.isPresent()) refreshView(manager, player, request, head);
                if (!connected(server, player)) return;
                if (!authorized(player)) {
                    send(player, Ack.status(request, Status.UNAUTHORIZED));
                } else if (!active(manager, player, request)) {
                    send(player, Ack.status(request, Status.STALE_SESSION));
                } else if (failure != null) {
                    sendFailure(player, request, failure, Status.UNKNOWN);
                } else if (receipt.isPresent()) {
                    send(player, Ack.received(request, receipt.orElseThrow()));
                } else if (request.lookupOnly()) {
                    send(player, Ack.status(request, Status.NO_RECEIPT));
                } else {
                    submitted = submit(server, manager, player, request, command, () -> active.remove(actor));
                }
            } finally {
                if (!submitted) active.remove(actor);
            }
        }, server);
    }

    private static boolean submit(MinecraftServer server, GameManager manager, ServerPlayer player, Request request,
            PathCommand command, Runnable release) {
        var head = manager.maps().pathSourceHead(request.mapId()).orElseThrow();
        if (head.equals(command.expected())) {
            var workspace = manager.mapAdmin().workspaceFor(player.getUUID());
            if (workspace.document().draftRevision() != request.edit().revision()) {
                manager.mapAdmin().resendView(player.getUUID(), request.edit().sessionId());
                send(player, Ack.status(request, Status.STALE_EDITOR));
                return false;
            }
            try {
                manager.mapAdmin().requirePathEdit(player, request.edit().revision(), command.action());
            } catch (IllegalArgumentException | net.methanium.veiled.server.runtime.VeiledOperationException rejected) {
                send(player, Ack.status(request, Status.INVALID_EDIT));
                return false;
            }
        }

        var submission = manager.maps().editPathSource(request.mapId(), command, CHANGES_PER_EDIT);
        if (!submission.admitted()) {
            send(player, Ack.status(request, Status.BUSY));
            return false;
        }
        submission.completion().whenCompleteAsync((result, failure) -> {
            release.run();
            if (result instanceof Confirmed confirmed) {
                confirmed.cleanupFailure().ifPresent(problem ->
                    Veiled.LOGGER.warn("Path edit settled after a storage error: {}", command.operationId(), problem));
                refreshView(manager, player, request, head);
            }

            if (!connected(server, player) || !authorized(player)) return;
            if (failure != null) {
                sendFailure(player, request, failure, Status.REJECTED);
            } else if (result instanceof Confirmed confirmed) {
                send(player, Ack.received(request, confirmed.outcome()));
            } else if (result instanceof Uncertain uncertain) {
                Veiled.LOGGER.warn("Path edit acknowledgement is uncertain: {}", command.operationId(), uncertain.failure());
                send(player, Ack.status(request, Status.UNKNOWN));
            }
        }, server);
        return true;
    }

    private static void refreshView(GameManager manager, ServerPlayer player, Request request, Revision priorHead) {
        try {
            var current = manager.maps().pathSourceHead(request.mapId()).orElseThrow();
            if (current.ordinal() > priorHead.ordinal()) manager.mapAdmin().pathSourceChanged(request.mapId());
            else if (active(manager, player, request)) manager.mapAdmin().resendView(player.getUUID(), request.edit().sessionId());
        } catch (RuntimeException failure) {
            Veiled.LOGGER.warn("Could not refresh the editor after path edit {}", request.edit().operationId(), failure);
        }
    }

    private static boolean connected(MinecraftServer server, ServerPlayer player) {
        return server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private static boolean authorized(ServerPlayer player) {
        return VeiledPermissions.canAdminister(player.createCommandSourceStack());
    }

    private static boolean active(GameManager manager, ServerPlayer player, Request request) {
        var workspace = manager.mapAdmin().workspaceFor(player.getUUID());
        return workspace != null && workspace.mapId().equals(request.mapId()) && workspace.participants().stream()
            .anyMatch(session -> session.administrator().equals(player.getUUID()) && session.sessionId().equals(request.edit().sessionId()));
    }

    private static void sendFailure(ServerPlayer player, Request request, Throwable failure, Status fallback) {
        Throwable cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
        var status = switch (cause) {
            case OperationIdConflict ignored -> Status.ID_CONFLICT;
            case EditAllowanceExceeded ignored -> Status.TOO_LARGE;
            default -> {
                Veiled.LOGGER.warn("Path edit storage failed: {}", request.edit().operationId(), cause);
                yield fallback;
            }
        };
        send(player, Ack.status(request, status));
    }

    private static void send(ServerPlayer player, Ack ack) {
        if (ServerPlayNetworking.canSend(player, Ack.TYPE)) ServerPlayNetworking.send(player, ack);
    }

    private PathEditReceiver() {}
}
