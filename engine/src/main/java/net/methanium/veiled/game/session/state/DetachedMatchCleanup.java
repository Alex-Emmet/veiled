package net.methanium.veiled.game.session.state;


import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.game.session.contract.MatchAuditOutput;
import net.methanium.veiled.game.items.photography.PhotographRepository;
import net.methanium.veiled.game.history.output.DetachedHistoryWork;
import net.methanium.veiled.game.history.output.HistoryDrain;

/** Retryable file writes that must never own a session or runtime world. */
public final class DetachedMatchCleanup {
    public enum JournalStep { NOT_REQUIRED, PENDING, SUCCEEDED, FAILED }

    public record JournalStatus(JournalStep output, boolean workerStopped, JournalStep resources) {}

    private final MatchId matchId;
    private final HistoryDrain journal;
    private final CompletableFuture<Void> journalFinished;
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
        journalFinished = journal == null ? CompletableFuture.completedFuture(null)
            : CompletableFuture.allOf(journal.outputCompletion(), journal.workerFinished(), journal.resourcesReleased())
                .handle((ignored, failure) -> null);
        this.audit = auditStore.prepare(matchId, seed, auditLog);
        this.narrative = narrative;
        this.photography = photography;
        state = new State(false, narrative == null, false);
    }

    public MatchId matchId() { return matchId; }

    public synchronized CompletableFuture<?> start() {
        poll();
        if (pending == null && !artifactsComplete()) {
            var work = new Work(matchId, audit, narrative, photography, state);
            lastFailure = null;
            try { pending = CompletableFuture.supplyAsync(work::run, WORKERS); }
            catch (java.util.concurrent.RejectedExecutionException rejected) { pending = CompletableFuture.failedFuture(rejected); }
        }
        if (pending == null) return journalFinished.copy();
        return journalFinished.isDone() ? pending : CompletableFuture.allOf(pending, journalFinished);
    }

    public synchronized boolean inFlight() {
        return pending != null || artifactsComplete() && !journalFinished.isDone();
    }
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

    private boolean artifactsComplete() {
        return state.auditSaved() && state.narrativeSaved() && state.photographsRemoved();
    }

    public synchronized boolean settled() {
        return artifactsComplete() && journalFinished.isDone();
    }

    public synchronized boolean complete() {
        poll();
        if (!settled()) return false;
        var status = journalStatus();
        return status.output() != JournalStep.FAILED && status.resources() != JournalStep.FAILED;
    }

    public JournalStatus journalStatus() {
        if (journal == null) return new JournalStatus(JournalStep.NOT_REQUIRED, true, JournalStep.NOT_REQUIRED);
        boolean workerStopped = journal.workerFinished().isDone();
        return new JournalStatus(step(journal.outputCompletion()), workerStopped, step(journal.resourcesReleased()));
    }

    private static JournalStep step(CompletableFuture<Void> completion) {
        if (completion.isCompletedExceptionally()) return JournalStep.FAILED;
        return completion.isDone() ? JournalStep.SUCCEEDED : JournalStep.PENDING;
    }

    public RuntimeException journalFailure() {
        if (journal == null) return null;
        var outputFailure = terminalFailure(journal.outputCompletion(), "Could not persist journal");
        var resourceFailure = terminalFailure(journal.resourcesReleased(), "Could not release journal resources");
        if (outputFailure == null) return resourceFailure;
        if (resourceFailure != null) outputFailure.addSuppressed(resourceFailure);
        return outputFailure;
    }

    private RuntimeException terminalFailure(CompletableFuture<Void> completion, String message) {
        if (!completion.isCompletedExceptionally()) return null;
        try {
            completion.join();
        } catch (CompletionException failure) {
            return new IllegalStateException(message + " for match " + matchId, failure.getCause());
        } catch (java.util.concurrent.CancellationException failure) {
            return new IllegalStateException(message + " for match " + matchId, failure);
        }
        return null;
    }

    public synchronized List<String> pendingSteps() {
        List<String> result = new ArrayList<>();
        if (!journalFinished.isDone()) result.add("journal");
        if (!state.auditSaved()) result.add("audit");
        if (!state.narrativeSaved()) result.add("narrative");
        if (!state.photographsRemoved()) result.add("photographs");
        return List.copyOf(result);
    }
}
