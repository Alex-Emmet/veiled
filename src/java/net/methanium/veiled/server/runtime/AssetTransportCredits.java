package net.methanium.veiled.server.runtime;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

final class AssetTransportCredits<C> {
    private static final class Send<C> {
        final C connection;
        final long bytes;
        boolean written, acknowledged;

        Send(C connection, long bytes) {
            this.connection = connection;
            this.bytes = bytes;
        }
    }

    private final long globalLimit;
    private final long connectionLimit;
    private final Map<C, Long> connections = new IdentityHashMap<>();
    private final Map<UUID, Send<C>> sends = new HashMap<>();
    private long retained;

    AssetTransportCredits(long globalLimit, long connectionLimit) {
        this.globalLimit = globalLimit;
        this.connectionLimit = connectionLimit;
    }

    synchronized UUID reserve(C connection, long bytes) {
        long used = connections.getOrDefault(connection, 0L);
        if (bytes <= 0 || bytes > globalLimit - retained || bytes > connectionLimit - used) return null;

        UUID id;
        do {
            id = UUID.randomUUID();
        } while (sends.containsKey(id));
        sends.put(id, new Send<>(connection, bytes));
        connections.put(connection, Math.addExact(used, bytes));
        retained = Math.addExact(retained, bytes);
        return id;
    }

    synchronized void written(UUID id, boolean success) {
        var send = sends.get(id);
        if (send == null) return;
        send.written = true;
        if (!success || send.acknowledged) release(id, send);
    }

    synchronized void acknowledge(C connection, UUID id) {
        var send = sends.get(id);
        if (send == null || send.connection != connection) return;
        send.acknowledged = true;
        if (send.written) release(id, send);
    }

    synchronized void retireClosed(Predicate<C> open) {
        var pending = sends.entrySet().iterator();
        while (pending.hasNext()) {
            var entry = pending.next();
            var send = entry.getValue();
            if (open.test(send.connection)) continue;

            send.acknowledged = true;
            if (send.written) {
                pending.remove();
                releaseBytes(send);
            }
        }
    }

    private void release(UUID id, Send<C> send) {
        sends.remove(id);
        releaseBytes(send);
    }

    private void releaseBytes(Send<C> send) {
        retained = Math.subtractExact(retained, send.bytes);
        long used = Math.subtractExact(connections.get(send.connection), send.bytes);
        if (used == 0) connections.remove(send.connection);
        else connections.put(send.connection, used);
    }
}
