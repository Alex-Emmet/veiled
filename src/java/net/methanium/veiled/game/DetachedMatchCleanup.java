package net.methanium.veiled.game;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.debug.MatchAuditStore;

/** Retryable file writes that must never own a session or runtime world. */
public final class DetachedMatchCleanup {
    private final MatchId matchId;
    private final long seed;
    private final MatchAuditStore auditStore;
    private final MatchAuditLog auditLog;
    private final PendingNarrativeWrite narrative;
    private boolean auditSaved;
    private boolean narrativeSaved;

    DetachedMatchCleanup(MatchId matchId, long seed, MatchAuditStore auditStore,
            MatchAuditLog auditLog, PendingNarrativeWrite narrative) {
        this.matchId = matchId;
        this.seed = seed;
        this.auditStore = auditStore;
        this.auditLog = auditLog;
        this.narrative = narrative;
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
        return failure;
    }

    public boolean complete() { return auditSaved && narrativeSaved; }

    public List<String> pendingSteps() {
        List<String> result = new ArrayList<>();
        if (!auditSaved) result.add("audit");
        if (!narrativeSaved) result.add("narrative");
        return List.copyOf(result);
    }
}
