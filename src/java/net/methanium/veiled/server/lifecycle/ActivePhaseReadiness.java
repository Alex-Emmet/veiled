package net.methanium.veiled.server.lifecycle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import net.methanium.veiled.game.session.contract.PhasePreparationRequest;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts.ActivePhaseClientStallPolicy;

final class ActivePhaseReadiness {
    private enum State { WAITING, ACKNOWLEDGED, DISCONNECT_REQUESTED, DISCONNECT_FAILED }
    private record Client(Object connection, Long token, long waitingSince, State state, Long rejectedAt) {}

    private final PhasePreparationRequest request;
    private final LongSupplier clock;
    private final long serverTimeout;
    private final long clientTimeout;
    private final ActivePhaseClientStallPolicy policy;
    private final long started;
    private final Map<UUID, Client> clients = new HashMap<>();
    private long serverProgressAt;
    private Long serverReadyAt;
    private long chunks, requiredChunks, portals, requiredPortals;
    private boolean chunksReady, serverReady;

    ActivePhaseReadiness(PhasePreparationRequest request, LongSupplier clock, long serverMillis, long clientMillis,
            ActivePhaseClientStallPolicy policy) {
        this.request = request;
        this.clock = clock;
        serverTimeout = TimeUnit.MILLISECONDS.toNanos(serverMillis);
        clientTimeout = TimeUnit.MILLISECONDS.toNanos(clientMillis);
        this.policy = policy;
        started = clock.getAsLong();
        serverProgressAt = started;
    }

    boolean serverProgress(long chunks, long requiredChunks, boolean chunksReady, long portals,
            long requiredPortals, boolean ready) {
        long now = clock.getAsLong();
        if (ready || chunks > this.chunks || portals > this.portals || chunksReady && !this.chunksReady)
            serverProgressAt = now;
        this.chunks = chunks;
        this.requiredChunks = requiredChunks;
        this.chunksReady = chunksReady;
        this.portals = portals;
        this.requiredPortals = requiredPortals;
        serverReady = ready;
        if (ready && serverReadyAt == null) serverReadyAt = now;
        return !ready && now - serverProgressAt >= serverTimeout;
    }

    void observe(UUID player, Object connection, Long token, boolean acknowledged) {
        var previous = clients.get(player);
        if (disconnecting(player, connection)) return;
        boolean sameConnection = previous != null && previous.connection() == connection;
        long waitingSince = !sameConnection || previous.state() == State.ACKNOWLEDGED
            ? clock.getAsLong() : previous.waitingSince();
        State state = acknowledged ? State.ACKNOWLEDGED
            : sameConnection && previous.state() == State.DISCONNECT_FAILED ? State.DISCONNECT_FAILED : State.WAITING;
        Long rejectedAt = sameConnection && !acknowledged ? previous.rejectedAt() : null;
        clients.put(player, new Client(connection, token, waitingSince, state, rejectedAt));
    }

    void acknowledge(UUID player, Object connection, long token) {
        var current = clients.get(player);
        if (current != null && (current.state() == State.WAITING || current.state() == State.DISCONNECT_FAILED)
                && current.connection() == connection && Objects.equals(current.token(), token)) {
            clients.put(player, new Client(connection, token, current.waitingSince(), State.ACKNOWLEDGED, null));
        }
    }

    void offline(UUID player) { clients.remove(player); }

    boolean disconnectsStalledClients() { return policy == ActivePhaseClientStallPolicy.DISCONNECT; }

    boolean disconnecting(UUID player, Object connection) {
        var client = clients.get(player);
        return client != null && client.connection() == connection && client.state() == State.DISCONNECT_REQUESTED;
    }

    boolean beginDisconnect(UUID player, Object connection, long token) {
        var client = clients.get(player);
        long now = clock.getAsLong();
        if (!disconnectsStalledClients() || client == null
                || client.state() == State.ACKNOWLEDGED || client.state() == State.DISCONNECT_REQUESTED
                || client.connection() != connection || !Objects.equals(client.token(), token)
                || !stalled(client, now) || client.rejectedAt() != null && now - client.rejectedAt() < clientTimeout) {
            return false;
        }

        clients.put(player, new Client(connection, token, client.waitingSince(), State.DISCONNECT_REQUESTED, null));
        return true;
    }

    void disconnectRejected(UUID player, Object connection, boolean failed) {
        var client = clients.get(player);
        if (client != null && client.connection() == connection && client.state() == State.DISCONNECT_REQUESTED) {
            clients.put(player, new Client(connection, client.token(), client.waitingSince(),
                failed ? State.DISCONNECT_FAILED : State.WAITING, clock.getAsLong()));
        }
    }

    private boolean stalled(Client client, long now) {
        return serverReady && (now - client.waitingSince() >= clientTimeout || now - serverReadyAt >= clientTimeout);
    }

    List<UUID> blockedClients() {
        long now = clock.getAsLong();
        var blocked = new ArrayList<UUID>();
        for (var entry : clients.entrySet()) {
            var client = entry.getValue();
            if (client.state() != State.ACKNOWLEDGED && stalled(client, now)) blocked.add(entry.getKey());
        }
        return blocked.stream().sorted().toList();
    }

    String diagnostics(RuntimeException failure) {
        var blocked = blockedClients();
        long waiting = clients.values().stream().filter(client -> client.state() != State.ACKNOWLEDGED).count();
        var dispositions = clients.entrySet().stream()
            .filter(entry -> entry.getValue().state() == State.DISCONNECT_REQUESTED
                || entry.getValue().state() == State.DISCONNECT_FAILED)
            .map(entry -> entry.getKey() + "=" + entry.getValue().state()).sorted().toList();
        String status = failure != null ? "SERVER_FAILED" : !serverReady ? "PREPARING_SERVER"
            : !blocked.isEmpty() ? "CLIENTS_BLOCKED" : waiting > 0 ? "WAITING_FOR_CLIENTS" : "READY";
        return "phase preparation " + request.source() + " revision=" + request.sourceRevision()
            + ", target=" + request.target() + ", sequence=" + request.sequence() + ", chunks=" + chunks + "/" + requiredChunks
            + ", portals=" + portals + "/" + requiredPortals + ", status=" + status
            + ", clientPolicy=" + policy + ", clientStallMillis=" + TimeUnit.NANOSECONDS.toMillis(clientTimeout)
            + ", waiting=" + waiting + ", blocked=" + blocked + ", disposition=" + dispositions
            + ", elapsedMs=" + TimeUnit.NANOSECONDS.toMillis(clock.getAsLong() - started)
            + ", failure=" + (failure == null ? "none" : failure.getClass().getSimpleName());
    }
}
