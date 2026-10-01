package net.methanium.veiled.journal;

import java.util.IdentityHashMap;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.NominationRecord;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

final class NarrativeFactIndex {
    private final IdentityHashMap<Object, RecordedFact<?>> facts = new IdentityHashMap<>();
    private final Map<Long, NominationRecord> nominationsById;

    NarrativeFactIndex(MatchLedger ledger) {
        for (var fact : ledger.timeline()) facts.put(fact.value(), fact);
        nominationsById = ledger.nominations().stream().collect(Collectors.toUnmodifiableMap(
            NominationRecord::nominationId, Function.identity()));
    }

    long requireId(Object value) {
        var fact = facts.get(value);
        if (fact == null) throw new IllegalArgumentException("Record is not present in the ledger timeline");
        return fact.id();
    }

    NominationRecord requireNomination(long nominationId) {
        var nomination = nominationsById.get(nominationId);
        if (nomination == null) throw new IllegalStateException("Vote outcome references unknown nomination " + nominationId);
        return nomination;
    }
}
