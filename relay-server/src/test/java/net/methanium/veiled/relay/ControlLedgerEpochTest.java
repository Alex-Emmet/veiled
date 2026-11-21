package net.methanium.veiled.relay;

import static net.methanium.veiled.hosting.protocol.relay.RelayMessages.REFRESH_CONTROL;
import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.hosting.protocol.relay.RelayControlProtocol;
import org.junit.jupiter.api.Test;

class ControlLedgerEpochTest {
    @Test void onlyTheLatestRefreshCanReplayAndEpochsNeverWrap() throws Exception {
        var ledger = new ControlLedgerEpoch(Long.MAX_VALUE - 1);
        var clears = new AtomicInteger();
        var id = UUID.randomUUID();
        var first = ledger.refresh(request(id, Long.MAX_VALUE - 1), clears::incrementAndGet);
        var retry = ledger.refresh(request(id, Long.MAX_VALUE - 1), clears::incrementAndGet);
        assertArrayEquals(first.body(), retry.body());
        assertNotEquals(first.requestId(), retry.requestId());
        assertEquals(Long.MAX_VALUE, ledger.current());
        assertEquals("operation_reused", ledger.refresh(request(id, Long.MAX_VALUE), clears::incrementAndGet).rejection());
        assertEquals("stale_ledger_epoch",
            ledger.refresh(request(UUID.randomUUID(), Long.MAX_VALUE - 1), clears::incrementAndGet).rejection());
        assertEquals("ledger_epoch_exhausted",
            ledger.refresh(request(UUID.randomUUID(), Long.MAX_VALUE), clears::incrementAndGet).rejection());
        assertEquals(Long.MAX_VALUE, ledger.current());
        assertEquals(1, clears.get());
    }

    private static RelayControlProtocol.Request request(UUID id, long epoch) {
        return new RelayControlProtocol.Request(UUID.randomUUID(), id, REFRESH_CONTROL, epoch, new byte[0]);
    }
}
