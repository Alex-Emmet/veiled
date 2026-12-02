package net.methanium.veiled.presentation.recap;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.presentation.recap.model.MatchRecap;

public final class MatchRecapCapture {
    private final net.methanium.veiled.game.content.ContentCatalog content;
    private final net.methanium.veiled.game.session.state.MatchId matchId;
    private MatchRecap recap;
    private boolean historyFailed;

    public MatchRecapCapture(GameSession session) {
        this.content = session.content();
        this.matchId = session.matchId();
    }
    public MatchRecap recap() { return recap; }
    public boolean historyFailed() { return historyFailed; }

    public void seal(net.methanium.veiled.game.history.output.FinalHistorySnapshot history) {
        if (recap != null) return;
        try {
            recap = new MatchRecapProjector().project(history, content);
        } catch (RuntimeException exception) {
            historyFailed = true;
            recap = new MatchRecapProjector().summary(history.result());
            net.methanium.veiled.Veiled.LOGGER.error("Could not project recap history for match {}. The committed result remains available.",
                matchId, exception);
        }
    }
}
