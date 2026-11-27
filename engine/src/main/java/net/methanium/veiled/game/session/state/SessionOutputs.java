package net.methanium.veiled.game.session.state;

import net.methanium.veiled.game.history.output.DetachedHistoryWork;
import net.methanium.veiled.game.history.output.FinalHistorySnapshot;

final class SessionOutputs {
    private final GameSession session;
    private final net.methanium.veiled.game.session.ending.MatchEndState matchEnd = new net.methanium.veiled.game.session.ending.MatchEndState();
    private boolean narrativeDetached;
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

    boolean historySealed() { return finalHistory != null; }

    void sealRecapHistory() {
        if (historySealed()) { prepareNarrative(); return; }
        if (session.phase() != MatchPhase.GAME_END) throw new IllegalStateException("Cannot seal recap before match end");
        if (!session.actionExecutions().terminalPrepared() || !session.resolution().terminalCleanupSettled())
            throw new IllegalStateException("Action finalisation is pending");
        if (session.outcome() != null && !session.resolution().stable())
            throw new IllegalStateException("Recap requested before stable finalisation");
        finalHistory = captureHistory();
        session.presentation().sealHistory(finalHistory);
        prepareNarrative();
    }

    boolean narrativePending() {
        return (session.outcome() != null || historySealed()) && !narrativeDetached
            && session.presentation().finalHistoryAvailable();
    }

    DetachedHistoryWork detachNarrativeWrite() {
        if (!narrativePending()) return null;
        if (preparedNarrative == null) session.sealRecapHistory();
        if (preparedNarrative == null) return null;
        narrativeDetached = true;
        return preparedNarrative;
    }

    void prepareNarrative() {
        if (!narrativePending() || preparedNarrative != null) return;
        preparedNarrative = session.presentation().prepareFinalHistory();
    }

}
