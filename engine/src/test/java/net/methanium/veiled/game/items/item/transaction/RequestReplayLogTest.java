package net.methanium.veiled.game.items.item.transaction;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RequestReplayLogTest {
    @Test
    void replayKeepsTheOriginalCommittedIdentityAfterAnInterveningItemMutation() {
        var replay = new RequestReplayLog<String, UUID>();
        UUID actor = UUID.randomUUID();
        var items = new ItemService(UUID.randomUUID(), new ItemCustodyService());
        var key = new RequestReplayLog.Key(actor, ItemRequestIds.create());
        var held = new net.methanium.veiled.game.items.item.model.ItemLocation.Held(actor, 0);
        var consumed = new net.methanium.veiled.game.items.item.model.ItemLocation.Consumed();

        assertInstanceOf(RequestReplayLog.Admission.Fresh.class, replay.admit(key, "create notebook"));
        var notebook = items.create(net.methanium.veiled.game.items.item.model.ItemKind.NOTEBOOK, held, 0, 1);
        replay.remember(key, "create notebook", notebook.id());
        items.moveFromSystem(notebook.id(), consumed, 2);

        assertEquals(new RequestReplayLog.Admission.Replay<>(notebook.id()), replay.admit(key, "create notebook"));
        assertEquals(consumed, items.require(notebook.id()).location());
    }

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

    @Test
    void expiryAndCloseRetireOnlyRememberedResultsAtTheirExactBoundaries() {
        long start = 1_000_000;
        var clock = new AtomicLong(start);
        var retained = new ArrayList<String>();
        var retired = new ArrayList<String>();
        var replay = new RequestReplayLog<String, String>(4, 4, clock::get, new ReplayRetention<String>() {
            @Override public void retained(RequestReplayLog.Key key, String result) { retained.add(result); }
            @Override public void retired(RequestReplayLog.Key key, String result) { retired.add(result); }
        });
        UUID actor = UUID.randomUUID();
        var first = new RequestReplayLog.Key(actor, id(start, 1));
        var failed = new RequestReplayLog.Key(actor, id(start + 1, 2));
        long futureEdge = start + ItemRequestIds.FUTURE_SKEW_MILLIS;
        var future = new RequestReplayLog.Key(actor, id(futureEdge, 3));
        var tooFar = new RequestReplayLog.Key(actor, id(futureEdge + 1, 4));
        var untimed = new RequestReplayLog.Key(actor, UUID.randomUUID());

        assertInstanceOf(RequestReplayLog.Admission.Fresh.class, replay.admit(first, "first"));
        replay.remember(first, "first", "first");
        replay.remember(first, "first", "first");
        assertInstanceOf(RequestReplayLog.Admission.Fresh.class, replay.admit(failed, "failed"));
        assertInstanceOf(RequestReplayLog.Admission.Fresh.class, replay.admit(future, "future"));
        replay.remember(future, "future", "future");
        assertInstanceOf(RequestReplayLog.Admission.Unavailable.class, replay.admit(tooFar, "outside window"));
        assertInstanceOf(RequestReplayLog.Admission.Fresh.class, replay.admit(untimed, "untimed"));
        replay.remember(untimed, "untimed", "untimed");
        assertEquals(List.of("first", "future", "untimed"), retained);

        long deadline = start + ItemRequestIds.RETENTION_MILLIS;
        replay.expire(deadline - 1);
        assertEquals(List.of(), retired);
        replay.expire(deadline);
        assertEquals(List.of("first"), retired);
        replay.expire(deadline + 1);
        assertThrows(IllegalStateException.class, () -> replay.remember(failed, "failed", "late"));
        assertEquals(List.of("first"), retired);
        assertInstanceOf(RequestReplayLog.Admission.Unavailable.class, replay.admit(first, "first"));

        replay.expire(futureEdge + ItemRequestIds.RETENTION_MILLIS);
        replay.close();
        replay.close();
        assertEquals(List.of("first", "future", "untimed"), retired);
    }

    private static UUID id(long issuedAt, long serial) {
        return new UUID((issuedAt << 16) | 0x7000, Long.MIN_VALUE | serial);
    }
}
