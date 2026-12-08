package net.methanium.veiled.client.network;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.session.ClientMatchLifecycleState;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Context;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload;
import net.methanium.veiled.network.payload.inventory.InventoryOutcomePayload;
import net.methanium.veiled.server.item.inventory.VeiledInventoryMenu;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.Connection;

public final class ClientParticipantRequests {
    public enum Submission {
        SUBMITTED, BUSY, UNAVAILABLE;

        public boolean submitted() { return this == SUBMITTED; }
    }

    private static final int TIMEOUT_TICKS = 20;
    private static final int MAX_SENDS = 4;
    private static final int MAX_PENDING = 64;
    private static final Map<Key, Pending> pending = new LinkedHashMap<>();
    private static final EnumSet<Family> RETAIN_UNRESOLVED = EnumSet.of(Family.SHOP_PURCHASE, Family.SHOP_CANCEL);
    private static final EnumSet<Family> INVENTORY = EnumSet.range(Family.INVENTORY_OPEN, Family.THROW_CANCEL);
    private static final EnumSet<Family> CLEANUP = EnumSet.of(Family.INVENTORY_CANCEL, Family.POPUP_CLOSE, Family.THROW_CANCEL);
    private static final Consumer<InventoryOperationResultPayload> IGNORE_RESULT = result -> {};
    private static long tick;

    static {
        INVENTORY.add(Family.OBSERVER_INVENTORY_OPEN);
    }

    private record Key(Family family, Context context, UUID operation) {}
    private record Pending(CustomPacketPayload payload, Connection connection, ClientRoomSession.Token generation,
            int attempts, long retryAt, Runnable expired, Consumer<InventoryOperationResultPayload> completed) {
        Pending retry(int attempts, long retryAt) {
            return new Pending(payload, connection, generation, attempts, retryAt, expired, completed);
        }
    }

    private ClientParticipantRequests() {}

    public static Submission send(Family family, UUID match, UUID operation, CustomPacketPayload payload) {
        return send(family, match, operation, payload, () -> {});
    }

    public static Submission send(Family family, UUID match, UUID operation, CustomPacketPayload payload, Runnable expired) {
        return send(new Key(family, new Context.Match(match), operation), payload, expired, IGNORE_RESULT);
    }

    // Retransmissions reuse this exact payload and operation ID until a correlated result or expiry.
    public static Submission send(Family family, Context context, UUID operation, CustomPacketPayload payload,
            Consumer<InventoryOperationResultPayload> completed, Runnable expired) {
        return send(new Key(family, context, operation), payload, expired, completed);
    }

    public static Submission sendReady(net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload payload) {
        return send(new Key(Family.READY, new Context.WaitingRoom(payload.token()), payload.operationId()), payload,
            () -> ClientRoomState.readyUnresolved(payload.operationId()), IGNORE_RESULT);
    }

    private static Submission send(Key key, CustomPacketPayload payload, Runnable expired,
            Consumer<InventoryOperationResultPayload> completed) {
        var listener = Minecraft.getInstance().getConnection();
        if (listener == null || !ClientPlayNetworking.canSend(payload.type())) return Submission.UNAVAILABLE;
        var connection = listener.getConnection();
        var generation = ClientRoomSession.token(connection);
        if (!connection.isConnected() || !ClientRoomSession.owns(generation, connection)) return Submission.UNAVAILABLE;
        if (pending.size() >= MAX_PENDING && !pending.containsKey(key)) return Submission.BUSY;
        ClientPlayNetworking.send(payload);
        pending.put(key, new Pending(payload, connection, generation, 1, tick + TIMEOUT_TICKS, expired, completed));
        return Submission.SUBMITTED;
    }

    public static void result(InventoryOperationResultPayload result) {
        var operation = pending.remove(new Key(result.family(), result.context(), result.operationId()));
        if (operation != null) operation.completed().accept(result);
    }

    public static boolean pending(Family family, Context context, UUID operation) {
        return pending.containsKey(new Key(family, context, operation));
    }

    // Stops retransmission; the server answers with the recorded outcome or keeps a tombstone so the ID never runs.
    public static void abandon(Family family, Context context, UUID operation) {
        var key = new Key(family, context, operation);
        if (pending.remove(key) != null) sendAbandonment(key);
    }

    public static void clear() {
        pending.clear();
    }

    private static void sendAbandonment(Key key) {
        UUID nonce = ClientGameplayOutbox.nonce();
        if (nonce == null || Minecraft.getInstance().getConnection() == null
                || !ClientPlayNetworking.canSend(InventoryOutcomePayload.TYPE)) return;
        ClientPlayNetworking.send(new InventoryOutcomePayload(nonce, key.family(), key.context(), key.operation(), true));
    }

    public static void deferred(RequestDeferredPayload reply) {
        var key = new Key(reply.family(), reply.context(), reply.operationId());
        var operation = pending.get(key);
        if (operation == null || operation.retryAt() == Long.MAX_VALUE) return;
        pending.put(key, operation.retry(operation.attempts(), tick + reply.retryAfterTicks()));
    }

    public static void complete(UUID match, UUID operation, Family... families) {
        var context = new Context.Match(match);
        for (var family : families) pending.remove(new Key(family, context, operation));
    }

    public static void completeReady(UUID operation) {
        pending.keySet().removeIf(key -> key.family() == Family.READY && key.operation().equals(operation));
    }

    public static boolean retryUnresolved(Family family, UUID match, UUID operation) {
        var key = new Key(family, new Context.Match(match), operation);
        var current = pending.get(key);
        if (current == null || current.retryAt() != Long.MAX_VALUE || !currentContext(key, current, Minecraft.getInstance())) {
            return false;
        }
        return send(key, current.payload(), current.expired(), current.completed()).submitted();
    }

    public static boolean unresolved(Family family, UUID match, UUID operation) {
        var current = pending.get(new Key(family, new Context.Match(match), operation));
        return current != null && current.retryAt() == Long.MAX_VALUE;
    }

    public static void tick(Minecraft client) {
        tick++;
        var expired = new java.util.ArrayList<Runnable>();
        var abandoned = new java.util.ArrayList<Key>();
        var iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var operation = entry.getValue();
            if (!currentContext(entry.getKey(), operation, client)) {
                iterator.remove();
                // Leaving the initiating menu resolves a submitted mutation without starting it again.
                if (entry.getKey().context() instanceof Context.Menu && INVENTORY.contains(entry.getKey().family())
                        && client.getConnection() != null
                        && client.getConnection().getConnection() == operation.connection()) abandoned.add(entry.getKey());
                continue;
            }
            if (tick < operation.retryAt()) continue;
            if (operation.attempts() >= MAX_SENDS || !ClientPlayNetworking.canSend(operation.payload().type())) {
                if (RETAIN_UNRESOLVED.contains(entry.getKey().family())) {
                    entry.setValue(operation.retry(operation.attempts(), Long.MAX_VALUE));
                } else {
                    iterator.remove();
                    // A timed-out mutation is unresolved; abandoning it guarantees the ID can no longer start late.
                    if (INVENTORY.contains(entry.getKey().family()) && !CLEANUP.contains(entry.getKey().family())) {
                        abandoned.add(entry.getKey());
                    }
                }
                expired.add(operation.expired());
                continue;
            }
            ClientPlayNetworking.send(operation.payload());
            entry.setValue(operation.retry(operation.attempts() + 1, tick + TIMEOUT_TICKS));
        }
        abandoned.forEach(ClientParticipantRequests::sendAbandonment);
        expired.forEach(Runnable::run);
    }

    private static boolean currentContext(Key key, Pending operation, Minecraft client) {
        var listener = client.getConnection();
        if (listener == null || listener.getConnection() != operation.connection()
                || !ClientRoomSession.owns(operation.generation(), operation.connection())) return false;
        return switch (key.context()) {
            case Context.Match match when key.family() == Family.OBSERVER_INVENTORY_OPEN ->
                ClientAudienceState.inObservedMatch() && match.id().equals(ClientAudienceState.matchId());
            case Context.Match match -> ClientGameState.view() != null && match.id().equals(ClientGameState.view().matchId())
                && (key.family() != Family.SHOP_READ || ClientMatchLifecycleState.inMatch(match.id()))
                && (ClientRoomState.view() == null || match.id().equals(ClientRoomState.view().matchId())
                    && ClientRoomState.view().surface() == net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT);
            case Context.WaitingRoom waiting -> ClientRoomState.view() != null
                && waiting.token().equals(ClientRoomState.view().readyToken());
            case Context.Menu menu -> CLEANUP.contains(key.family()) || client.player != null
                && client.player.containerMenu instanceof VeiledInventoryMenu current && current.matches(menu.key())
                && ClientGameState.view() != null && menu.key().matchId().equals(ClientGameState.view().matchId());
        };
    }
}
