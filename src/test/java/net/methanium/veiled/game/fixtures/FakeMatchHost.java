package net.methanium.veiled.game.fixtures;

import net.methanium.veiled.game.history.output.FinalHistorySnapshot;
import net.methanium.veiled.game.session.ending.MatchEndPresentation;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.presentation.recap.MatchRecapCapture;
import net.methanium.veiled.presentation.recap.ending.MatchEndPlan;

public final class FakeMatchHost extends EngineTestHost {
    @Override
    protected EndingPresentation endingPresentation(GameSession session) {
        return new EndingPresentation() {
            private final MatchRecapCapture recap = new MatchRecapCapture(session);

            public void sealHistory(FinalHistorySnapshot history) { recap.seal(history); }
            public boolean historySealed() { return recap.recap() != null; }
            public MatchEndPresentation prepareMatchEnd() {
                var plan = MatchEndPlan.prepare(recap.recap());
                return new MatchEndPresentation(plan.contentHash(), plan.recap().story().subtitles().size(), plan.complete());
            }
        };
    }
}
