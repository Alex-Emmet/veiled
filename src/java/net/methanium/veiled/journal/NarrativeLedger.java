package net.methanium.veiled.journal;

import java.util.ArrayList;
import java.util.List;

public final class NarrativeLedger {
    private final List<NarrativeFact> facts = new ArrayList<>();
    private long nextSequence;

    public void add(java.util.function.LongFunction<NarrativeFact> factFactory) {
        facts.add(factFactory.apply(nextSequence++));
    }

    public List<NarrativeFact> facts() {
        return List.copyOf(facts);
    }
}
