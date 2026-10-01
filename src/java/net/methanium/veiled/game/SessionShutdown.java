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
    private boolean auditSaved;
    private boolean transientStateCleared;
    private boolean presentationEnded;
    private boolean positionsCleared;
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
        RuntimeException ancillaryFailure = null;
        if (session.narrativePending()) {
            try {
                session.saveNarrative();
            } catch (java.io.IOException | RuntimeException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure,
                    new IllegalStateException("Could not save narrative dossier for match " + session.matchId(), exception));
            }
        }
        if (!journalClosed) {
            try {
                if (session.journal() != null) {
                    if (session.outcome() == null) {
                        session.journal().section("Match End");
                        session.journal().line("The match ended without a resolved winner.");
                    }
                    session.journal().close();
                }
                journalClosed = true;
            } catch (RuntimeException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure, exception);
            }
        }
        if (!auditSaved) {
            try {
                auditStore.save(session.matchId(), session.seed(), auditLog);
                auditSaved = true;
            } catch (java.io.IOException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure,
                    new IllegalStateException("Could not save audit log for match " + session.matchId(), exception));
            } catch (RuntimeException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure, exception);
            }
        }
        if (!transientStateCleared) {
            try {
                lifecycle.clearTransientState();
                session.meeting().clearPendingNomineePresentation();
                transientStateCleared = true;
            } catch (RuntimeException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure, exception);
            }
        }
        if (!presentationEnded) {
            try {
                if (presentationStarted) session.presentation().endMatch();
                presentationEnded = true;
            } catch (RuntimeException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure, exception);
            }
        }
        if (!positionsCleared) {
            try {
                session.positionController().clear();
                positionsCleared = true;
            } catch (RuntimeException exception) {
                ancillaryFailure = appendFailure(ancillaryFailure, exception);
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
                    ancillaryFailure = appendFailure(ancillaryFailure, exception);
                }
            }
        }
        closed = shutdownComplete();
        return new ShutdownProgress(readyForWorldRelease(), ancillaryShutdownComplete(), worldFailure,
            ancillaryFailure);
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
        if (failure != null) throw failure;
    }

    boolean readyForWorldRelease() {
        return releasedParticipants.size() == session.players().size();
    }

    boolean ancillaryShutdownComplete() {
        return !session.narrativePending() && journalClosed && auditSaved && transientStateCleared && presentationEnded
            && positionsCleared && endedViews.size() == session.players().size();
    }

    List<String> pendingAncillaryShutdownSteps() {
        List<String> pending = new java.util.ArrayList<>();
        if (session.narrativePending()) pending.add("narrative");
        if (!journalClosed) pending.add("journal");
        if (!auditSaved) pending.add("audit");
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
