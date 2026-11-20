package net.methanium.veiled.server.connection.network;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestProtocol.Receipt;
import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestProtocol.Status;

final class GameplayReceiptLedger {
    private static final int RETAINED = 64;
    private record Terminal(String fingerprint, Receipt receipt) {}

    final UUID nonce = UUID.randomUUID();
    private final Map<Long, Terminal> terminal = new LinkedHashMap<>();
    private long next = 1;
    private String pendingFingerprint;
    private boolean invoking;

    Receipt previous(long sequence, String fingerprint) {
        if (sequence > next) return reply(sequence, Status.OUT_OF_ORDER);
        if (sequence == next) {
            if (pendingFingerprint != null && !pendingFingerprint.equals(fingerprint)) return reply(sequence, Status.REJECTED);
            return invoking ? complete(sequence, fingerprint, Status.FAULTED) : null;
        }
        Terminal recorded = terminal.get(sequence);
        if (recorded == null) return reply(sequence, Status.RETIRED);
        return recorded.fingerprint().equals(fingerprint) ? recorded.receipt() : reply(sequence, Status.REJECTED);
    }

    Receipt busy(long sequence, String fingerprint) {
        pendingFingerprint = fingerprint;
        return reply(sequence, Status.BUSY);
    }

    void beginInvocation(String fingerprint) {
        pendingFingerprint = fingerprint;
        invoking = true;
    }

    Receipt complete(long sequence, String fingerprint, Status status) {
        if (sequence != next) throw new IllegalStateException("Gameplay sequence is not current");
        next = Math.incrementExact(next);
        pendingFingerprint = null;
        invoking = false;
        Receipt receipt = reply(sequence, status);
        terminal.put(sequence, new Terminal(fingerprint, receipt));
        if (terminal.size() > RETAINED) terminal.remove(terminal.keySet().iterator().next());
        return receipt;
    }

    Receipt reply(long sequence, Status status) {
        return new Receipt(nonce, sequence, status, next, status == Status.BUSY ? 4 : 0);
    }
}
