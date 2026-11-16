package net.methanium.veiled.game;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.lifecycle.MatchLifecycleController;
import net.methanium.veiled.game.player.GamePlayer;

final class SessionShutdown {
    private final GameSession session;
    private final MatchLifecycleController lifecycle;
    private final MatchAuditStore auditStore;
    private final MatchAuditLog auditLog;
    private boolean closed;
    boolean presentationStarted;
    private boolean journalClosed;
    private net.methanium.veiled.journal.AsyncJournalSink.Drain journalDrain;
    private DetachedMatchCleanup detachedCleanup;
    private boolean transientStateCleared;
    private boolean presentationEnded;
    private boolean positionsCleared;
    private boolean itemSystemsClosed;
    private final Set<UUID> releasedParticipants = new java.util.HashSet<>();
    private final Set<UUID> endedViews = new java.util.HashSet<>();

    SessionShutdown(GameSession session, MatchLifecycleController lifecycle, MatchAuditStore auditStore, MatchAuditLog auditLog) {
        this.session = session;
        this.lifecycle = lifecycle;
        this.auditStore = auditStore;
        this.auditLog = auditLog;
    }

    ShutdownProgress attemptShutdown() {
        if (closed) return new ShutdownProgress(true, true, null, null);
        RuntimeException worldFailure = null;
        if ((presentationStarted || session.outcome() != null) && session.sealedRecap() == null) {
            session.beginGameEnd();
        }
        if (!journalClosed) {
            try {
                if (session.journal() != null) {
                    if (session.outcome() == null) {
                        session.journal().section("Match End");
                        session.journal().line("The match ended without a resolved winner.");
                    }
                    journalDrain = session.journal().finishAsync();
                }
                journalClosed = true;
            } catch (RuntimeException exception) {
                worldFailure = appendFailure(worldFailure, exception);
            }
        }
        if (!transientStateCleared) {
            try {
                lifecycle.clearTransientState();
                session.meeting().clearPendingNomineePresentation();
                transientStateCleared = true;
            } catch (RuntimeException exception) {
                worldFailure = appendFailure(worldFailure, exception);
            }
        }
        if (!presentationEnded) {
            try {
                if (presentationStarted) session.presentation().endMatch();
                presentationEnded = true;
            } catch (RuntimeException exception) {
                worldFailure = appendFailure(worldFailure, exception);
            }
        }
        if (!positionsCleared) {
            try {
                session.positionController().clear();
                positionsCleared = true;
            } catch (RuntimeException exception) {
                worldFailure = appendFailure(worldFailure, exception);
            }
        }
        for (GamePlayer gamePlayer : session.players()) {
            UUID id = gamePlayer.id();
            if (!releasedParticipants.contains(id)) {
                try {
                    session.host().releaseParticipant(id);
                    releasedParticipants.add(id);
                } catch (RuntimeException exception) {
                    worldFailure = appendFailure(worldFailure, exception);
                    continue;
                }
            }
            if (!endedViews.contains(id)) {
                try {
                    session.views().sessionEnded(id);
                    endedViews.add(id);
                } catch (RuntimeException exception) {
                    worldFailure = appendFailure(worldFailure, exception);
                }
            }
        }
        if (releaseCriticalComplete() && !itemSystemsClosed) {
            try {
                session.itemSystems().close();
                itemSystemsClosed = true;
            } catch (RuntimeException exception) {
                worldFailure = appendFailure(worldFailure, exception);
            }
        }
        if (releaseCriticalComplete() && itemSystemsClosed && detachedCleanup == null) {
            try {
                detachedCleanup = new DetachedMatchCleanup(session.matchId(), session.seed(), auditStore,
                    auditLog, session.detachNarrativeWrite(), session.photography().detachCleanup(), journalDrain);
            } catch (RuntimeException exception) {
                worldFailure = appendFailure(worldFailure, exception);
            }
        }
        closed = releaseCriticalComplete() && detachedCleanup != null;
        return new ShutdownProgress(closed, true, worldFailure, null);
    }

    private static RuntimeException appendFailure(RuntimeException current, RuntimeException next) {
        if (next == null) return current;
        if (current == null) return next;
        current.addSuppressed(next);
        return current;
    }

    void shutdown() {
        ShutdownProgress progress = attemptShutdown();
        RuntimeException failure = appendFailure(progress.worldFailure(), progress.ancillaryFailure());
        if (closed) detachedCleanup.start();
        if (failure != null) throw failure;
    }

    boolean readyForWorldRelease() {
        return closed;
    }

    private boolean releaseCriticalComplete() {
        return journalClosed && transientStateCleared && presentationEnded && positionsCleared
            && releasedParticipants.size() == session.players().size();
    }

    DetachedMatchCleanup detachedCleanup() {
        if (!closed || detachedCleanup == null) {
            throw new IllegalStateException("Shutdown cleanup has not been detached");
        }
        return detachedCleanup;
    }

    boolean ancillaryShutdownComplete() {
        return detachedCleanup != null && detachedCleanup.complete();
    }

    List<String> pendingAncillaryShutdownSteps() {
        List<String> pending = new java.util.ArrayList<>();
        if (session.narrativePending()) pending.add("narrative");
        if (!journalClosed) pending.add("journal");
        if (detachedCleanup != null) pending.addAll(detachedCleanup.pendingSteps());
        if (!transientStateCleared) pending.add("transient-state");
        if (!presentationEnded) pending.add("presentation");
        if (!positionsCleared) pending.add("positions");
        int missingViews = session.players().size() - endedViews.size();
        if (missingViews > 0) pending.add("session-ended-views:" + missingViews);
        return List.copyOf(pending);
    }

    boolean shutdownComplete() {
        return readyForWorldRelease() && ancillaryShutdownComplete();
    }

}
