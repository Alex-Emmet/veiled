package net.methanium.veiled.game.session.state;


import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.game.session.contract.MatchAuditOutput;
import net.methanium.veiled.game.items.photography.PhotographRepository;
import net.methanium.veiled.game.history.output.DetachedHistoryWork;
import net.methanium.veiled.game.history.output.HistoryDrain;

/** Retryable file writes that must never own a session or runtime world. */
public final class DetachedMatchCleanup {
    private final MatchId matchId;
    private final HistoryDrain journal;
    private final MatchAuditOutput.PreparedWrite audit;
    private final DetachedHistoryWork narrative;
    private final PhotographRepository photography;
    private record State(boolean auditSaved, boolean narrativeSaved, boolean photographsRemoved) {}
    private record Attempt(State state, RuntimeException failure) {}
    private State state;
    private java.util.concurrent.CompletableFuture<Attempt> pending;
    private RuntimeException lastFailure;
    // Process-owned, bounded workers. Each server drains the futures it admitted before releasing its lifetime.
    private static final java.util.concurrent.ThreadPoolExecutor WORKERS = new java.util.concurrent.ThreadPoolExecutor(2, 2, 0,
        java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(16), task -> {
            var thread = new Thread(task, "Veiled-Detached-Storage"); thread.setDaemon(true); return thread;
        }, new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());

    DetachedMatchCleanup(MatchId matchId, long seed, MatchAuditOutput auditStore,
            MatchAuditLog auditLog, DetachedHistoryWork narrative, PhotographRepository photography, HistoryDrain journal) {
        this.matchId = matchId;
        this.journal = journal;
        this.audit = auditStore.prepare(matchId, seed, auditLog);
        this.narrative = narrative;
        this.photography = photography;
        state = new State(false, narrative == null, false);
    }

    public MatchId matchId() { return matchId; }

    public synchronized java.util.concurrent.CompletableFuture<?> start() {
        poll();
        if (pending != null) return journal == null ? pending : java.util.concurrent.CompletableFuture.allOf(pending, journal.workerFinished());
        if (complete()) return java.util.concurrent.CompletableFuture.completedFuture(null);
        var work = new Work(matchId, audit, narrative, photography, state);
        lastFailure = null;
        try { pending = java.util.concurrent.CompletableFuture.supplyAsync(work::run, WORKERS); }
        catch (java.util.concurrent.RejectedExecutionException rejected) { pending = java.util.concurrent.CompletableFuture.failedFuture(rejected); }
        return journal == null ? pending : java.util.concurrent.CompletableFuture.allOf(pending, journal.workerFinished());
    }

    public synchronized boolean inFlight() { return pending != null; }
    public synchronized boolean ready() { return pending != null && pending.isDone(); }

    public synchronized RuntimeException poll() {
        if (pending == null || !pending.isDone()) return lastFailure;
        try { var attempt = pending.join(); state = attempt.state(); lastFailure = attempt.failure(); }
        catch (RuntimeException failure) { lastFailure = failure; }
        pending = null;
        return lastFailure;
    }

    private record Work(MatchId matchId, MatchAuditOutput.PreparedWrite audit, DetachedHistoryWork narrative,
            PhotographRepository photography, State previous) {
    Attempt run() {
        boolean auditSaved = previous.auditSaved(), narrativeSaved = previous.narrativeSaved(), photographsRemoved = previous.photographsRemoved();
        RuntimeException failure = null;
        if (!auditSaved) {
            try {
                audit.save();
                auditSaved = true;
            } catch (IOException | RuntimeException exception) {
                failure = new IllegalStateException("Could not save audit log for match " + matchId, exception);
            }
        }
        if (!narrativeSaved) {
            try {
                narrative.save();
                narrativeSaved = true;
            } catch (IOException | RuntimeException exception) {
                RuntimeException next = new IllegalStateException(
                    "Could not save narrative for match " + matchId, exception);
                if (failure == null) failure = next;
                else failure.addSuppressed(next);
            }
        }
        if (!photographsRemoved) {
            try {
                photographsRemoved = photography.cleanupWhenIdle();
            } catch (IOException | RuntimeException exception) {
                RuntimeException next = new IllegalStateException(
                    "Could not remove photographs for match " + matchId, exception);
                if (failure == null) failure = next;
                else failure.addSuppressed(next);
            }
        }
        return new Attempt(new State(auditSaved, narrativeSaved, photographsRemoved), failure);
    }
    }

    public synchronized boolean complete() { poll(); return state.auditSaved() && state.narrativeSaved() && state.photographsRemoved()
        && (journal == null || journal.workerFinished().isDone()); }

    public synchronized List<String> pendingSteps() {
        poll();
        List<String> result = new ArrayList<>();
        if (journal != null && !journal.workerFinished().isDone()) result.add("journal");
        if (!state.auditSaved()) result.add("audit");
        if (!state.narrativeSaved()) result.add("narrative");
        if (!state.photographsRemoved()) result.add("photographs");
        return List.copyOf(result);
    }
}
