package net.methanium.veiled.game.history;

import java.util.AbstractList;
import java.util.List;
import java.util.RandomAccess;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;

// A frozen ledger prefix whose one-based fact IDs follow its list positions.
public final class CommittedTimeline extends AbstractList<RecordedFact<?>> implements RandomAccess {
    private final List<RecordedFact<?>> facts;

    CommittedTimeline(List<RecordedFact<?>> facts) {
        this.facts = SegmentedList.freeze(facts);
    }

    @Override public RecordedFact<?> get(int index) { return facts.get(index); }
    @Override public int size() { return facts.size(); }
}
