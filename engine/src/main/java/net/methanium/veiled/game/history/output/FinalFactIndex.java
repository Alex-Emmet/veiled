package net.methanium.veiled.game.history.output;

import java.util.List;
import java.util.Optional;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.game.history.CommittedTimeline;
import net.methanium.veiled.game.history.HistoryView;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;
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

public final class FinalFactIndex implements HistoryView {
    private final List<RecordedFact<?>> timeline;
    private final Map<Class<?>, List<?>> values;
    private final Map<Long, RecordedFact<?>> byId;

    public FinalFactIndex(List<? extends RecordedFact<?>> timeline) {
        this.timeline = timeline instanceof CommittedTimeline committed ? committed : SegmentedList.freeze(timeline);
        var grouped = new HashMap<Class<?>, List<Object>>();
        var ids = new HashMap<Long, RecordedFact<?>>();
        for (var fact : this.timeline) {
            grouped.computeIfAbsent(fact.value().getClass(), ignored -> new ArrayList<>()).add(fact.value());
            if (ids.put(fact.id(), fact) != null) throw new IllegalArgumentException("Duplicate fact ID");
        }
        var frozen = new HashMap<Class<?>, List<?>>();
        grouped.forEach((type, entries) -> frozen.put(type, List.copyOf(entries)));
        values = Map.copyOf(frozen);
        byId = Map.copyOf(ids);
    }

    @Override public List<RecordedFact<?>> timeline() { return timeline; }

    @SuppressWarnings("unchecked")
    public <T> List<T> values(Class<T> type) {
        return (List<T>) values.getOrDefault(type, List.of());
    }

    public Optional<RecordedFact<?>> fact(long id) { return Optional.ofNullable(byId.get(id)); }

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
