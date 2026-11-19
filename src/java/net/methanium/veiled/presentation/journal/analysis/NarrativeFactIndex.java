package net.methanium.veiled.presentation.journal.analysis;

import java.util.IdentityHashMap;
import net.methanium.veiled.game.history.HistoryView;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.UUID;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.meeting.QualificationBlockRecord;
import net.methanium.veiled.game.history.meeting.VoteRecord;

final class NarrativeFactIndex {
    private final IdentityHashMap<Object, RecordedFact<?>> facts = new IdentityHashMap<>();
    private final Map<Long, NominationRecord> nominationsById;
    private final Map<Long, RecordedFact<?>> factsById = new java.util.HashMap<>();
    private final HistoryView ledger;

    NarrativeFactIndex(HistoryView ledger) {
        this.ledger = ledger;
        for (var fact : ledger.timeline()) {
            facts.put(fact.value(), fact);
            factsById.put(fact.id(), fact);
        }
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

    RecordedFact<?> requireFact(long id) {
        var fact = factsById.get(id);
        if (fact == null) throw new IllegalStateException("Unknown ledger fact " + id);
        return fact;
    }

    java.util.Optional<NightStatusApplicationRecord> statusApplication(QualificationBlockRecord block, UUID target) {
        return ledger.statusApplications().stream().filter(status -> status.actor().equals(block.sourceActor()))
            .filter(status -> status.abilityInstanceId().equals(block.sourceAbilityInstanceId()))
            .filter(status -> status.abilityId().equals(block.sourceAbilityId()))
            .filter(status -> status.statusId().equals(block.statusId()) && status.target().equals(target))
            .filter(status -> status.round() == block.statusAppliedRound()).findFirst();
    }

    java.util.Optional<VoteRecord> vote(long nominationId, UUID voter) {
        return ledger.votes().stream().filter(vote -> vote.nominationId() == nominationId)
            .filter(vote -> vote.voter().equals(voter)).findFirst();
    }
}
