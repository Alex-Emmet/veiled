package net.methanium.veiled.game.session.state;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;


import net.methanium.veiled.game.session.lifecycle.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import net.methanium.veiled.debug.MatchAuditLog;
import net.methanium.veiled.game.session.contract.MatchAuditOutput;
import net.methanium.veiled.game.session.lifecycle.MatchLifecycleController;
import net.methanium.veiled.game.participant.player.GamePlayer;

final class SessionShutdown {
    private final GameSession session;
    private final MatchLifecycleController lifecycle;
    private final MatchAuditOutput auditStore;
    private final MatchAuditLog auditLog;
    private boolean closed;
    boolean presentationStarted;
    private boolean journalClosed;
    private net.methanium.veiled.game.history.output.HistoryDrain journalDrain;
    private DetachedMatchCleanup detachedCleanup;
    private boolean transientStateCleared;
    private boolean presentationEnded;
    private boolean positionsCleared;
    private boolean itemSystemsClosed;
    private final Set<UUID> releasedParticipants = new java.util.HashSet<>();
    private final Set<UUID> endedViews = new java.util.HashSet<>();
    private final Set<UUID> failedViews = new java.util.HashSet<>();
    private int participantCursor;

    SessionShutdown(GameSession session, MatchLifecycleController lifecycle, MatchAuditOutput auditStore, MatchAuditLog auditLog) {
        this.session = session;
        this.lifecycle = lifecycle;
        this.auditStore = auditStore;
        this.auditLog = auditLog;
    }

    ShutdownProgress attemptShutdown() {
        return attemptShutdown(() -> true);
    }

    private boolean terminalHistoryRequired() {
        return presentationStarted || session.outcome() != null;
    }

    boolean prepareRelease(long serverTick, BooleanSupplier shutdownAllowance) {
        session.host().requireOwnerThread();
        if (!terminalHistoryRequired()) return true;
        session.matchEnd().admitTermination();
        if (session.historyHandoffPrepared() && lifecycle.terminalEntryComplete()) return session.terminalPublicationsSettled();
        if (shutdownAllowance != null && !shutdownAllowance.getAsBoolean()) return false;

        lifecycle.beginGameEnd(serverTick);
        if (shutdownAllowance == null) lifecycle.advanceTerminalPreparation(serverTick);
        else lifecycle.prepareTerminalForShutdown(shutdownAllowance);
        return session.historyHandoffPrepared() && lifecycle.terminalEntryComplete() && session.terminalPublicationsSettled();
    }

    ShutdownProgress attemptShutdown(BooleanSupplier mayStartParticipant) {
        if (closed) return new ShutdownProgress(true, true, null, null);
        RuntimeException worldFailure = null;
        if (terminalHistoryRequired() && (!session.historyHandoffPrepared() || !lifecycle.terminalEntryComplete())) {
            if (session.phase() != MatchPhase.GAME_END) session.beginGameEnd();
            else lifecycle.advanceTerminalPreparation(session.sampledServerTick());
            if (!session.historyHandoffPrepared() || !lifecycle.terminalEntryComplete())
                return new ShutdownProgress(false, false, null, null);
        }
        if (terminalHistoryRequired() && !session.terminalPublicationsSettled())
            return new ShutdownProgress(false, false, null, null);
        if (!journalClosed) {
            try {
                if (session.journal() != null) {
                    if (session.outcome() == null) {
                        session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.UnresolvedEnd()));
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
        var players = List.copyOf(session.players());
        for (int checked = 0; checked < players.size(); checked++) {
            UUID id = players.get(participantCursor).id();
            boolean released = releasedParticipants.contains(id);
            boolean viewEnded = endedViews.contains(id);
            if ((!released || !viewEnded) && !mayStartParticipant.getAsBoolean()) break;
            participantCursor = (participantCursor + 1) % players.size();
            if (!released) {
                try {
                    if (!session.host().tryReleaseParticipant(id)) continue;
                    releasedParticipants.add(id);
                } catch (RuntimeException exception) {
                    worldFailure = appendFailure(worldFailure, exception);
                    continue;
                }
            }
            if (!viewEnded) {
                try {
                    session.views().sessionEnded(id);
                    endedViews.add(id);
                    failedViews.remove(id);
                } catch (RuntimeException exception) {
                    failedViews.add(id);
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
                    auditLog, session.ledger().latestFactId(), session.detachNarrativeWrite(),
                    session.photography().detachCleanup(), journalDrain);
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
            && releasedParticipants.size() == session.players().size()
            && endedViews.size() + failedViews.size() == session.players().size();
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
