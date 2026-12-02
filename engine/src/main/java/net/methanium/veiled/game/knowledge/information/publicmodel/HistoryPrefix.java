package net.methanium.veiled.game.knowledge.information.publicmodel;

import java.util.function.Consumer;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

// Walks the ledger prefix fixed at construction; later appends are never visited.
public final class HistoryPrefix {
    private final MatchLedger ledger;
    private final long throughFact;
    private long nextFact = 1;

    public HistoryPrefix(MatchLedger ledger) {
        this.ledger = ledger;
        this.throughFact = ledger.latestFactId();
    }

    public long throughFact() {
        return throughFact;
    }

    // Spends one operation per fact and returns false when the budget runs out first.
    public boolean visit(ResolutionWorkBudget budget, Consumer<RecordedFact<?>> visitor) {
        while (nextFact <= throughFact) {
            if (!budget.trySpend()) return false;
            visitor.accept(ledger.fact(nextFact++).orElseThrow());
        }
        return true;
    }
}
