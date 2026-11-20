package net.methanium.veiled.game.items.item.transaction;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class RequestReplayLogTest {
    @Test
    void expiredRequestsStayExpiredAcrossClockRollbackAndReleaseOwnerCapacity() {
        long start = 1_000_000;
        var clock = new AtomicLong(start);
        var replay = new RequestReplayLog<String, String>(1, 2, clock::get);
        UUID actor = UUID.randomUUID();
        var first = new RequestReplayLog.Key(actor, id(start, 1));
        var second = new RequestReplayLog.Key(actor, id(start + 1, 2));

        assertInstanceOf(RequestReplayLog.Admission.Fresh.class, replay.admit(first, "save"));
        replay.remember(first, "save", "saved");
        assertEquals(new RequestReplayLog.Admission.Replay<>("saved"), replay.admit(first, "save"));
        assertInstanceOf(RequestReplayLog.Admission.Conflict.class, replay.admit(first, "different"));
        assertInstanceOf(RequestReplayLog.Admission.Unavailable.class, replay.admit(second, "next"));

        clock.set(start + ItemRequestIds.RETENTION_MILLIS);
        assertInstanceOf(RequestReplayLog.Admission.Fresh.class, replay.admit(second, "next"));
        clock.set(start);
        assertInstanceOf(RequestReplayLog.Admission.Unavailable.class, replay.admit(first, "save"));
    }

    private static UUID id(long issuedAt, long serial) {
        return new UUID((issuedAt << 16) | 0x7000, Long.MIN_VALUE | serial);
    }
}
