package net.methanium.veiled.game.history;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.death.DeathRecord;

public final class MatchHistory {
    private final List<NominationRecord> nominations = new ArrayList<>();
    private final List<VoteRecord> votes = new ArrayList<>();
    private final List<ExecutionRecord> executions = new ArrayList<>();
    private final List<DeathRecord> deaths = new ArrayList<>();
    private final List<MeetingRecord> meetings = new ArrayList<>();
    private final List<RoleChangeRecord> roleChanges = new ArrayList<>();
    private final List<PublicActionRecord> publicActions = new ArrayList<>();

    public void nomination(NominationRecord record) { nominations.add(record); }
    public void vote(VoteRecord record) { votes.add(record); }
    public void execution(ExecutionRecord record) { executions.add(record); }
    public void death(DeathRecord record) { deaths.add(record); }
    public void meeting(MeetingRecord record) { meetings.add(record); }
    public void roleChanged(RoleChangeRecord record) { roleChanges.add(record); }
    public void publicAction(PublicActionRecord record) { publicActions.add(record); }

    public List<NominationRecord> nominations() { return List.copyOf(nominations); }
    public List<VoteRecord> votes() { return List.copyOf(votes); }
    public List<ExecutionRecord> executions() { return List.copyOf(executions); }
    public List<DeathRecord> deaths() { return List.copyOf(deaths); }
    public List<MeetingRecord> meetings() { return List.copyOf(meetings); }
    public List<RoleChangeRecord> roleChanges() { return List.copyOf(roleChanges); }
    public List<PublicActionRecord> publicActions() { return List.copyOf(publicActions); }

    public List<NominationRecord> nominationsInRound(int round) {
        return nominations.stream().filter(value -> value.round() == round).toList();
    }

    public List<VoteRecord> votesInRound(int round) {
        return votes.stream().filter(value -> value.round() == round).toList();
    }

    public List<ExecutionRecord> executionsInRound(int round) {
        return executions.stream().filter(value -> value.round() == round).toList();
    }

    public List<DeathRecord> deathsInRound(int round) {
        return deaths.stream().filter(value -> value.round() == round).toList();
    }

    public List<DeathRecord> deathsTonight(int round) {
        return deaths.stream().filter(value -> value.round() == round)
            .filter(value -> value.phase() == MatchPhase.NIGHT_RESOLUTION).toList();
    }

    public List<NominationRecord> nominationsToday(int round) { return nominationsInRound(round); }
    public List<VoteRecord> votesToday(int round) { return votesInRound(round); }
    public List<DeathRecord> deathsToday(int round) { return deathsInRound(round); }
    public Optional<ExecutionRecord> executionToday(int round) {
        List<ExecutionRecord> values = executionsInRound(round);
        return values.isEmpty() ? Optional.empty() : Optional.of(values.get(values.size() - 1));
    }

    public boolean hadExecution(int round) { return !executionsInRound(round).isEmpty(); }

    public boolean hasMeetingRecord(int round) {
        return meetings.stream().anyMatch(record -> record.round() == round);
    }

    public Optional<MeetingRecord> meetingInRound(int round) {
        return meetings.stream().filter(record -> record.round() == round).findFirst();
    }

    public Optional<UUID> executedPlayer(int round) {
        return executionsInRound(round).stream().map(ExecutionRecord::player).findFirst();
    }
}
