package net.methanium.veiled.game.session.state;

import net.methanium.veiled.game.history.output.DetachedHistoryWork;
import net.methanium.veiled.game.history.output.FinalHistorySnapshot;

final class SessionOutputs {
    private final GameSession session;
    private final net.methanium.veiled.game.session.ending.MatchEndState matchEnd = new net.methanium.veiled.game.session.ending.MatchEndState();
    private boolean narrativeDetached;
    private boolean narrativePrepared;
    private boolean presentationAccepted;
    private DetachedHistoryWork preparedNarrative;
    private FinalHistorySnapshot finalHistory;

    SessionOutputs(GameSession session) { this.session = session; }

    FinalHistorySnapshot historySnapshot() {
        return finalHistory == null ? captureHistory() : finalHistory;
    }

    private FinalHistorySnapshot captureHistory() {
        return session.ledger().snapshot(FinalResultCapture.capture(session), session.publicDeathAnnouncements());
    }

    net.methanium.veiled.game.session.ending.MatchEndState matchEnd() { return matchEnd; }

    boolean historySealed() { return presentationAccepted; }

    boolean handoffPrepared() {
        return presentationAccepted && (narrativePrepared || !narrativePending());
    }

    void sealRecapHistory() {
        if (session.phase() != MatchPhase.GAME_END) throw new IllegalStateException("Cannot seal recap before match end");
        if (finalHistory == null) {
            if (!session.actionExecutions().terminalPrepared() || !session.resolution().terminalCleanupSettled())
                throw new IllegalStateException("Action finalisation is pending");
            if (session.outcome() != null && !session.resolution().stable())
                throw new IllegalStateException("Recap requested before stable finalisation");
            finalHistory = captureHistory();
        }
        if (!presentationAccepted) {
            session.presentation().sealHistory(finalHistory);
            presentationAccepted = true;
        }
        prepareNarrative();
    }

    boolean narrativePending() {
        return presentationAccepted && !narrativeDetached
            && session.presentation().finalHistoryAvailable();
    }

    DetachedHistoryWork detachNarrativeWrite() {
        if (!narrativePending()) return null;
        prepareNarrative();
        narrativeDetached = true;
        return preparedNarrative;
    }

    private void prepareNarrative() {
        if (!narrativePending() || narrativePrepared) return;
        preparedNarrative = session.presentation().prepareFinalHistory();
        narrativePrepared = true;
    }

}
