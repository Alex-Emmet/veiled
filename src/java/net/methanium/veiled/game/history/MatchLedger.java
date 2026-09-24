package net.methanium.veiled.game.history;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.information.Observation;

public final class MatchLedger {
    private final List<NominationRecord> nominations = new ArrayList<>();
    private final List<VoteRecord> votes = new ArrayList<>();
    private final List<ExecutionRecord> executions = new ArrayList<>();
    private final List<DeathRecord> deaths = new ArrayList<>();
    private final List<MeetingRecord> meetings = new ArrayList<>();
    private final List<RoleChangeRecord> roleChanges = new ArrayList<>();
    private final List<PublicActionRecord> publicActions = new ArrayList<>();
    private final List<NightProtectionRecord> protections = new ArrayList<>();
    private final List<NightLethalAttemptRecord> lethalAttempts = new ArrayList<>();
    private final List<NightStatusApplicationRecord> statusApplications = new ArrayList<>();
    private final List<GrimoireOpportunityRecord> grimoireOpportunities = new ArrayList<>();
    private final List<ObservationLedgerRecord> observations = new ArrayList<>();
    private final List<VoteOutcomeRecord> voteOutcomes = new ArrayList<>();
    private long nextNarrativeSequence;

    public void nomination(NominationRecord record) { nominations.add(record); }
    public void vote(VoteRecord record) { votes.add(record); }
    public void execution(ExecutionRecord record) { executions.add(record); }
    public void death(DeathRecord record) { deaths.add(record); }
    public void meeting(MeetingRecord record) { meetings.add(record); }
    public void roleChanged(RoleChangeRecord record) { roleChanges.add(record); }
    public void publicAction(PublicActionRecord record) { publicActions.add(record); }
    public void protection(NightProtectionRecord record) { protections.add(record); }
    public void lethalAttempt(NightLethalAttemptRecord record) { lethalAttempts.add(record); }
    public void statusApplication(NightStatusApplicationRecord record) { statusApplications.add(record); }
    public void grimoireOpportunity(GrimoireOpportunityRecord record) { grimoireOpportunities.add(record); }
    public ObservationLedgerRecord observation(Observation observation) {
        var record = new ObservationLedgerRecord(nextNarrativeSequence++, observation);
        observations.add(record);
        return record;
    }
    public VoteOutcomeRecord voteOutcome(int round, long tick, UUID nominee, List<UUID> shownYes,
            List<UUID> effectiveYes, int yesVotes, int requiredVotes, int qualificationScore,
            boolean qualified) {
        return voteOutcome(round, tick, nominee, shownYes, effectiveYes, yesVotes, requiredVotes,
            qualificationScore, qualified, yesVotes, false, List.of());
    }

    public VoteOutcomeRecord voteOutcome(int round, long tick, UUID nominee, List<UUID> shownYes,
            List<UUID> effectiveYes, int yesVotes, int requiredVotes, int qualificationScore,
            boolean qualified, int placementScore, boolean thresholdBypassed, List<UUID> blockSources) {
        var record = new VoteOutcomeRecord(nextNarrativeSequence++, round, tick, nominee,
            shownYes, effectiveYes, yesVotes, requiredVotes, qualificationScore, qualified,
            placementScore, thresholdBypassed, blockSources);
        voteOutcomes.add(record);
        return record;
    }

    public List<NominationRecord> nominations() { return List.copyOf(nominations); }
    public List<VoteRecord> votes() { return List.copyOf(votes); }
    public List<ExecutionRecord> executions() { return List.copyOf(executions); }
    public List<DeathRecord> deaths() { return List.copyOf(deaths); }
    public List<MeetingRecord> meetings() { return List.copyOf(meetings); }
    public List<RoleChangeRecord> roleChanges() { return List.copyOf(roleChanges); }
    public List<PublicActionRecord> publicActions() { return List.copyOf(publicActions); }
    public List<NightProtectionRecord> protections() { return List.copyOf(protections); }
    public List<NightLethalAttemptRecord> lethalAttempts() { return List.copyOf(lethalAttempts); }
    public List<NightStatusApplicationRecord> statusApplications() { return List.copyOf(statusApplications); }
    public List<GrimoireOpportunityRecord> grimoireOpportunities() { return List.copyOf(grimoireOpportunities); }
    public List<ObservationLedgerRecord> observations() { return List.copyOf(observations); }
    public List<VoteOutcomeRecord> voteOutcomes() { return List.copyOf(voteOutcomes); }

    public List<NightProtectionRecord> protectionsTonight(int round) {
        return protections.stream().filter(record -> record.round() == round).toList();
    }

    public List<NightLethalAttemptRecord> lethalAttemptsTonight(int round) {
        return lethalAttempts.stream().filter(record -> record.round() == round).toList();
    }

    public List<NightStatusApplicationRecord> statusApplicationsTonight(int round) {
        return statusApplications.stream().filter(record -> record.round() == round).toList();
    }

    public List<GrimoireOpportunityRecord> grimoireOpportunitiesTonight(int round) {
        return grimoireOpportunities.stream().filter(record -> record.round() == round).toList();
    }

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
