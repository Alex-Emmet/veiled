package net.methanium.veiled.journal;

import java.util.IdentityHashMap;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.RecordedFact;

final class NarrativeFactIndex {
    private final IdentityHashMap<Object, RecordedFact<?>> facts = new IdentityHashMap<>();

    NarrativeFactIndex(MatchLedger ledger) {
        for (var fact : ledger.timeline()) facts.put(fact.value(), fact);
    }

    long requireId(Object value) {
        var fact = facts.get(value);
        if (fact == null) throw new IllegalArgumentException("Record is not present in the ledger timeline");
        return fact.id();
    }
}
