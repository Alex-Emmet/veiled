package net.methanium.veiled.server.hosting.map;

import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload.Result.Kind;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload.Refresh;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload.RefreshResult.Status;
import net.methanium.veiled.network.payload.setup.map.SelectionStamp;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SelectionReplayLedgerTest {
    private static final InstalledMapSelection MAP = new InstalledMapSelection("0".repeat(64), "map", 1, "world", 1);
    private final UUID room = UUID.randomUUID();
    private final UUID scope = UUID.randomUUID();
    private final SelectionReplayLedger ledger = new SelectionReplayLedger(room, scope, 0);

    @Test void duplicateCommandsRetainTheirExactOutcome() {
        var command = command(ledger, UUID.randomUUID(), false);
        var ticket = admit(ledger, command);
        var changed = command(ledger, command.stamp().operation(), true);
        var pending = assertInstanceOf(SelectionReplayLedger.Reply.class,
            ledger.admit(command, () -> fail("Duplicate checked admission"), "storage_uncertain")).result();

        assertEquals(Kind.IN_PROGRESS, pending.kind());
        assertEquals("storage_uncertain", pending.diagnostic());
        assertEquals(Kind.OPERATION_REUSED, kind(ledger, changed));
        var recorded = complete(ticket);
        assertSame(recorded, assertInstanceOf(SelectionReplayLedger.Reply.class,
            ledger.admit(command, () -> fail("Replay checked admission"), "")).result());
        assertEquals(Kind.OPERATION_REUSED, kind(ledger, changed));
    }

    @Test void priorRetainedFailureReplaysWithTheUnchangedRevisionAndReleasesRefresh() {
        var command = command(ledger, UUID.randomUUID(), false);
        var ticket = admit(ledger, command);
        var refresh = new Refresh(room, scope, ledger.epoch(), UUID.randomUUID());
        assertEquals(Status.BUSY, ledger.refresh(refresh, true).status());

        var priorRetained = new SetupApplyResultPayload(room, command.stamp().operation(),
            SetupApplyResultPayload.Status.INVALID, command.expectedConfigRevision(), "error.veiled.setup.storage_failed");
        var recorded = ticket.complete(priorRetained);
        var replay = assertInstanceOf(SelectionReplayLedger.Reply.class,
            ledger.admit(command, () -> fail("Terminal replay checked fresh admission"), "")).result();

        assertSame(recorded, replay);
        assertEquals(priorRetained, replay.terminal());
        assertEquals(Status.REFRESHED, ledger.refresh(refresh, true).status());
    }

    @Test void pendingEntriesReserveCapacityAndPreventRefresh() {
        var pending = command(ledger, UUID.randomUUID(), false);
        var ticket = admit(ledger, pending);
        for (int i = 1; i < SelectionReplayLedger.CAPACITY; i++)
            complete(admit(ledger, command(ledger, UUID.randomUUID(), false)));

        var blocked = command(ledger, UUID.randomUUID(), false);
        var refresh = new Refresh(room, scope, ledger.epoch(), UUID.randomUUID());
        assertEquals(Kind.REFRESH_REQUIRED, kind(ledger, blocked));
        assertEquals(Kind.IN_PROGRESS, kind(ledger, pending));
        assertEquals(Status.BUSY, ledger.refresh(refresh, true).status());
        complete(ticket);
        assertEquals(Kind.TERMINAL, kind(ledger, pending));
        assertEquals(Status.BUSY, ledger.refresh(refresh, false).status());
        assertEquals(Status.REFRESHED, ledger.refresh(refresh, true).status());
        assertEquals(Kind.STALE_SCOPE, kind(ledger, pending));
        assertEquals(Kind.STALE_SCOPE, kind(ledger, blocked));
        admit(ledger, command(ledger, blocked.stamp().operation(), false));
    }

    @Test void failedWorkerAdmissionReleasesOnlyItsOwnSlot() {
        var command = command(ledger, UUID.randomUUID(), false);
        var reply = assertInstanceOf(SelectionReplayLedger.Reply.class, ledger.admit(command, () -> false, "")).result();
        assertEquals(Kind.RETRY_LATER, reply.kind());
        var rejected = admit(ledger, command);
        rejected.notAdmitted();
        var admitted = admit(ledger, command);
        assertThrows(IllegalStateException.class, rejected::notAdmitted);
        assertThrows(IllegalStateException.class, () -> complete(rejected));
        assertEquals(Kind.IN_PROGRESS, kind(ledger, command));
        complete(admitted);
        assertThrows(IllegalStateException.class, admitted::notAdmitted);
    }

    @Test void refreshReceiptsReplayWithoutRotatingAgain() {
        var first = new Refresh(room, scope, 0, UUID.randomUUID());
        var receipt = ledger.refresh(first, true);
        assertEquals(1, receipt.currentEpoch());
        assertSame(receipt, ledger.refresh(first, false));
        assertEquals(Status.OPERATION_REUSED, ledger.refresh(new Refresh(room, scope, 1, first.refreshId()), true).status());

        var second = new Refresh(room, scope, 1, UUID.randomUUID());
        assertEquals(2, ledger.refresh(second, true).currentEpoch());
        var stale = ledger.refresh(first, true);
        assertEquals(Status.STALE_EPOCH, stale.status());
        assertEquals(2, stale.currentEpoch());
        assertEquals(Status.STALE_SCOPE,
            ledger.refresh(new Refresh(room, UUID.randomUUID(), 2, UUID.randomUUID()), true).status());
    }

    @Test void epochOverflowPreservesReceipts() {
        var exhausted = new SelectionReplayLedger(room, scope, Long.MAX_VALUE);
        var command = command(exhausted, UUID.randomUUID(), false);
        complete(admit(exhausted, command));

        assertEquals(Status.EXHAUSTED, exhausted.refresh(new Refresh(room, scope, exhausted.epoch(), UUID.randomUUID()), true).status());
        assertEquals(Long.MAX_VALUE, exhausted.epoch());
        assertEquals(Kind.TERMINAL, kind(exhausted, command));
    }

    @Test void delayedCompletionCannotAffectTheNextEpoch() {
        var operation = UUID.randomUUID();
        var cancelled = admit(ledger, command(ledger, operation, false));
        complete(cancelled);
        ledger.refresh(new Refresh(room, scope, 0, UUID.randomUUID()), true);

        var replacement = command(ledger, operation, true);
        var ticket = admit(ledger, replacement);
        assertThrows(IllegalStateException.class, () -> complete(cancelled));
        assertEquals(Kind.IN_PROGRESS, kind(ledger, replacement));
        complete(ticket);
    }

    @Test void exactActorScopesAreIndependentAndRetirementPreservesPendingTickets() {
        var scopes = new SelectionReplayLedger.Scopes<Object>();
        var identity = UUID.randomUUID();
        var actor = new Object();
        var otherIdentity = UUID.randomUUID();
        var other = new Object();
        var operation = UUID.randomUUID();
        var original = scopes.discover(room, identity, actor);
        var independent = scopes.discover(room, otherIdentity, other);
        var originalCommand = command(original, operation, false);
        var otherCommand = command(independent, operation, true);
        var ticket = admit(original, originalCommand);
        complete(admit(independent, otherCommand));

        assertSame(original, scopes.discover(room, identity, actor));
        assertNull(scopes.find(room, otherIdentity, other, original.scope()));
        assertEquals(Status.REFRESHED, independent.refresh(new Refresh(room, independent.scope(), 0, UUID.randomUUID()), true).status());
        assertEquals(Kind.IN_PROGRESS, kind(original, originalCommand));

        scopes.retire(identity, actor);
        assertNull(scopes.find(room, identity, actor, original.scope()));
        var replacement = new Object();
        var live = scopes.discover(room, identity, replacement);
        assertNotEquals(original.scope(), live.scope());
        scopes.retire(identity, actor);
        assertSame(live, scopes.find(room, identity, replacement, live.scope()));
        complete(ticket);
        assertEquals(Kind.TERMINAL, kind(original, originalCommand));
        assertEquals(Kind.STALE_SCOPE, kind(live, originalCommand));

        scopes.prune(room, editor -> editor == other);
        assertNull(scopes.find(room, identity, replacement, live.scope()));
        assertSame(independent, scopes.find(room, otherIdentity, other, independent.scope()));
        scopes.prune(UUID.randomUUID(), editor -> true);
        assertNull(scopes.find(room, otherIdentity, other, independent.scope()));
    }

    private SelectHostedMapPayload command(SelectionReplayLedger ledger, UUID operation, boolean clearOverrides) {
        return new SelectHostedMapPayload(room, new SelectionStamp(ledger.scope(), ledger.epoch(), operation), 1, 2, "release", MAP, clearOverrides);
    }

    private static SelectionReplayLedger.Ticket admit(SelectionReplayLedger ledger, SelectHostedMapPayload command) {
        return assertInstanceOf(SelectionReplayLedger.Ticket.class, ledger.admit(command, () -> true, ""));
    }

    private static SelectHostedMapPayload.Result complete(SelectionReplayLedger.Ticket ticket) {
        var command = ticket.command;
        return ticket.complete(new SetupApplyResultPayload(command.roomEpoch(), command.stamp().operation(),
            SetupApplyResultPayload.Status.APPLIED, 3, ""));
    }

    private static Kind kind(SelectionReplayLedger ledger, SelectHostedMapPayload command) {
        return assertInstanceOf(SelectionReplayLedger.Reply.class, ledger.admit(command, () -> true, "")).result().kind();
    }
}
