package net.methanium.veiled.game.history.output;

import java.util.List;
import java.util.Optional;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.HistoryView;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.information.KnowledgeGrantRecord;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.life.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.history.role.PlayerInitialState;
import net.methanium.veiled.game.history.role.RoleChangeRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;

public record FinalHistorySnapshot(FinalResultSnapshot result, List<RecordedFact<HistoryFact>> facts) implements HistoryView {
    public FinalHistorySnapshot {
        java.util.Objects.requireNonNull(result);
        facts = List.copyOf(facts);
        long previous = 0;
        boolean foundOutcome = result.outcomeFactId() == 0;
        for (var fact : facts) {
            java.util.Objects.requireNonNull(fact.context());
            if (fact.id() <= previous || !fact.value().getClass().isRecord())
                throw new IllegalArgumentException("Invalid committed history fact");
            previous = fact.id();
            if (fact.id() == result.outcomeFactId() && fact.value() instanceof MatchOutcomeRecord) foundOutcome = true;
        }
        if (previous != result.throughFactId() || result.evaluatedAfterFactId() > previous || !foundOutcome)
            throw new IllegalArgumentException("Final history does not match its result boundary");
    }
    @Override public List<RecordedFact<?>> timeline() { return facts.stream().<RecordedFact<?>>map(fact -> fact).toList(); }
    private <T> List<T> values(Class<T> type) {
        return facts.stream().map(RecordedFact::value).filter(type::isInstance).map(type::cast).toList();
    }
    @Override public List<DeathRecord> deaths() { return values(DeathRecord.class); }
    @Override public List<ExecutionRecord> executions() { return values(ExecutionRecord.class); }
    @Override public List<PlayerInitialState> initialPlayers() { return values(PlayerInitialState.class); }
    @Override public List<KnowledgeGrantRecord> knowledgeGrants() { return values(KnowledgeGrantRecord.class); }
    @Override public List<NightLethalAttemptRecord> lethalAttempts() { return values(NightLethalAttemptRecord.class); }
    @Override public List<NominationRecord> nominations() { return values(NominationRecord.class); }
    @Override public Optional<MatchOutcomeRecord> outcome() { return values(MatchOutcomeRecord.class).stream().findFirst(); }
    @Override public List<RoleChangeRecord> roleChanges() { return values(RoleChangeRecord.class); }
    @Override public List<NightStatusApplicationRecord> statusApplications() { return values(NightStatusApplicationRecord.class); }
    @Override public List<VoteOutcomeRecord> voteOutcomes() { return values(VoteOutcomeRecord.class); }
    @Override public List<VoteRecord> votes() { return values(VoteRecord.class); }
}
