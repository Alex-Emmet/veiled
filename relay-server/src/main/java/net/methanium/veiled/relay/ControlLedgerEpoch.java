package net.methanium.veiled.relay;

import java.io.IOException;
import java.util.UUID;
import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.relay.RelayControlProtocol;
import net.methanium.veiled.hosting.protocol.relay.RelayMessages;

final class ControlLedgerEpoch {
    private long current;
    private record Refresh(UUID id, long epoch) {}
    private Refresh latest;

    ControlLedgerEpoch() {}

    ControlLedgerEpoch(long initial) {
        current = initial;
    }

    long current() { return current; }

    RelayControlProtocol.Response refresh(RelayControlProtocol.Request request, Runnable clear) throws IOException {
        long expected = request.ledgerEpoch();
        if (latest != null && latest.id().equals(request.operationId())) {
            if (expected != latest.epoch()) return RelayTransportServer.rejection(request, "operation_reused", 0);
            return receipt(request);
        }
        if (expected != current) return RelayTransportServer.rejection(request, "stale_ledger_epoch", 0);

        long next;
        try {
            next = Math.incrementExact(current);
        } catch (ArithmeticException exhausted) {
            return RelayTransportServer.rejection(request, "ledger_epoch_exhausted", 0);
        }
        latest = new Refresh(request.operationId(), expected);
        clear.run();
        current = next;
        return receipt(request);
    }

    private RelayControlProtocol.Response receipt(RelayControlProtocol.Request request) throws IOException {
        return new RelayControlProtocol.Response(request.requestId(), request.operationId(), request.operation(),
            RelayMessages.CONTROL_REFRESHED, request.ledgerEpoch(), HostingProtocol.encode(out -> out.writeLong(current)), null, 0);
    }
}
