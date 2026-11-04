package net.methanium.veiled.game;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.photography.PhotographyService;
import net.methanium.veiled.journal.PendingNarrativeWrite;

/** Retryable file writes that must never own a session or runtime world. */
public final class DetachedMatchCleanup {
    private final MatchId matchId;
    private final long seed;
    private final MatchAuditStore auditStore;
    private final MatchAuditLog auditLog;
    private final PendingNarrativeWrite narrative;
    private final PhotographyService photography;
    private boolean auditSaved;
    private boolean narrativeSaved;
    private boolean photographsRemoved;

    DetachedMatchCleanup(MatchId matchId, long seed, MatchAuditStore auditStore,
            MatchAuditLog auditLog, PendingNarrativeWrite narrative, PhotographyService photography) {
        this.matchId = matchId;
        this.seed = seed;
        this.auditStore = auditStore;
        this.auditLog = auditLog;
        this.narrative = narrative;
        this.photography = photography;
        narrativeSaved = narrative == null;
    }

    public MatchId matchId() { return matchId; }

    public RuntimeException attempt() {
        RuntimeException failure = null;
        if (!auditSaved) {
            try {
                auditStore.save(matchId, seed, auditLog);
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
                photography.cleanup();
                photographsRemoved = true;
            } catch (IOException | RuntimeException exception) {
                RuntimeException next = new IllegalStateException(
                    "Could not remove photographs for match " + matchId, exception);
                if (failure == null) failure = next;
                else failure.addSuppressed(next);
            }
        }
        return failure;
    }

    public boolean complete() { return auditSaved && narrativeSaved && photographsRemoved; }

    public List<String> pendingSteps() {
        List<String> result = new ArrayList<>();
        if (!auditSaved) result.add("audit");
        if (!narrativeSaved) result.add("narrative");
        if (!photographsRemoved) result.add("photographs");
        return List.copyOf(result);
    }
}
