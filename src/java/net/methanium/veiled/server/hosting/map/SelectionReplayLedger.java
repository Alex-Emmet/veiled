package net.methanium.veiled.server.hosting.map;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload.Result;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload.Refresh;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload.RefreshResult;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload.RefreshResult.Status;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;

final class SelectionReplayLedger {
    static final int CAPACITY = 256;

    static final class Scopes<A> {
        private record Session<A>(A actor, SelectionReplayLedger ledger) {}
        private final Map<UUID, Session<A>> live = new HashMap<>();

        SelectionReplayLedger discover(UUID room, UUID identity, A actor) {
            var session = live.get(identity);
            if (session != null && session.actor() == actor && session.ledger().room.equals(room)) return session.ledger();

            var ledger = new SelectionReplayLedger(room, UUID.randomUUID(), 0);
            live.put(identity, new Session<>(actor, ledger));
            return ledger;
        }

        SelectionReplayLedger find(UUID room, UUID identity, A actor, UUID scope) {
            var session = live.get(identity);
            if (session == null || session.actor() != actor || !session.ledger().matches(room, scope)) return null;
            return session.ledger();
        }

        void retire(UUID identity, A actor) {
            var session = live.get(identity);
            if (session != null && session.actor() == actor) live.remove(identity);
        }

        void prune(UUID room, Predicate<A> authorized) {
            live.values().removeIf(session -> !session.ledger().room.equals(room) || !authorized.test(session.actor()));
        }
    }

    sealed interface Admission permits Ticket, Reply {}
    record Reply(Result result) implements Admission {}

    final class Ticket implements Admission {
        final SelectHostedMapPayload command;
        private Result terminal;

        private Ticket(SelectHostedMapPayload command) { this.command = command; }

        Result complete(SetupApplyResultPayload result) {
            requirePending();
            terminal = new Result(room, command.stamp(), Result.Kind.TERMINAL, result, "");
            pendingCount--;
            return terminal;
        }

        void notAdmitted() {
            requirePending();
            entries.remove(command.stamp().operation());
            pendingCount--;
        }

        private void requirePending() {
            if (terminal != null || entries.get(command.stamp().operation()) != this)
                throw new IllegalStateException("Selection ticket is no longer pending");
        }
    }

    private final UUID room;
    private final UUID scope;
    private final Map<UUID, Ticket> entries = new HashMap<>();
    private long epoch;
    private int pendingCount;
    private RefreshResult latestRefresh;

    SelectionReplayLedger(UUID room, UUID scope, long epoch) {
        this.room = room;
        this.scope = scope;
        this.epoch = epoch;
    }

    UUID scope() { return scope; }
    long epoch() { return epoch; }

    private boolean matches(UUID room, UUID scope) {
        return this.room.equals(room) && this.scope.equals(scope);
    }

    Admission admit(SelectHostedMapPayload command, BooleanSupplier canAdmit, String pendingDiagnostic) {
        var stamp = command.stamp();
        if (!matches(command.roomEpoch(), stamp.scope()) || stamp.epoch() != epoch)
            return reply(command, Result.Kind.STALE_SCOPE, "error.veiled.setup.unavailable");

        var previous = entries.get(stamp.operation());
        if (previous != null) {
            if (!previous.command.equals(command))
                return reply(command, Result.Kind.OPERATION_REUSED, "error.veiled.setup.operation_reused");
            return previous.terminal == null
                ? reply(command, Result.Kind.IN_PROGRESS, pendingDiagnostic) : new Reply(previous.terminal);
        }

        if (entries.size() >= CAPACITY) return reply(command, Result.Kind.REFRESH_REQUIRED, "");
        if (!canAdmit.getAsBoolean()) return reply(command, Result.Kind.RETRY_LATER,
            pendingDiagnostic.isEmpty() ? "error.veiled.setup.saving" : pendingDiagnostic);

        var ticket = new Ticket(command);
        entries.put(stamp.operation(), ticket);
        pendingCount++;
        return ticket;
    }

    private static Reply reply(SelectHostedMapPayload command, Result.Kind kind, String diagnostic) {
        return new Reply(new Result(command.roomEpoch(), command.stamp(), kind, null, diagnostic));
    }

    RefreshResult refresh(Refresh request, boolean roomQuiescent) {
        if (!matches(request.roomEpoch(), request.scope()))
            return new RefreshResult(request, Status.STALE_SCOPE, request.expectedEpoch());
        if (latestRefresh != null && latestRefresh.request().refreshId().equals(request.refreshId())) {
            return latestRefresh.request().equals(request)
                ? latestRefresh : new RefreshResult(request, Status.OPERATION_REUSED, request.expectedEpoch());
        }

        if (request.expectedEpoch() != epoch) return new RefreshResult(request, Status.STALE_EPOCH, epoch);
        if (!roomQuiescent || pendingCount != 0) return new RefreshResult(request, Status.BUSY, epoch);
        if (epoch == Long.MAX_VALUE) return new RefreshResult(request, Status.EXHAUSTED, epoch);

        var receipt = new RefreshResult(request, Status.REFRESHED, epoch + 1);
        entries.clear();
        epoch = receipt.currentEpoch();
        latestRefresh = receipt;
        return receipt;
    }
}
