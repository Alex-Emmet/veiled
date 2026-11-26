package net.methanium.veiled.presentation.recap;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.content.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.history.meeting.BallotCheckpointRecord;
import net.methanium.veiled.game.history.meeting.BallotCloseRecord;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.output.FinalFactIndex;
import net.methanium.veiled.game.history.action.ActionExecutionId;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.action.DeferredChoiceCommitted;
import net.methanium.veiled.game.history.meeting.VoteLockedRecord;
import net.methanium.veiled.game.history.information.ObservationDeliveryRecord;

/** A short-lived index used while projecting the authoritative ledger. */
public final class RecapFactIndex {
    private final List<RecordedFact<?>> facts;
    private final java.util.function.LongFunction<Optional<RecordedFact<?>>> lookup;
    private final Map<Long, RecordedFact<BallotCheckpointRecord>> checkpoints = new HashMap<>();
    private final Map<Long, RecordedFact<BallotCloseRecord>> closes = new HashMap<>();
    private final Map<Long, RecordedFact<net.methanium.veiled.game.history.meeting.VoteOutcomeRecord>> voteOutcomes = new HashMap<>();
    private final Map<ActionExecutionId, RecordedFact<?>> decisions = new HashMap<>();
    private final Map<ActionExecutionId, RecordedFact<?>> resolutions = new HashMap<>();
    private final Map<Long, Set<ActionExecutionId>> effects = new HashMap<>();
    private final Map<Long, Map<UUID, VoteLockedRecord>> lockedVotes = new HashMap<>();
    private final Set<Long> deliveredGenerations = new HashSet<>();
    private record ExecutionDeath(UUID player, long batch) {}
    private final Map<net.methanium.veiled.game.history.meeting.BallotRef, Long> nominations = new HashMap<>();
    private final Set<ExecutionDeath> executionDeaths = new HashSet<>();
    private record ClaimKey(String rule, UUID owner, int generation) {}
    private final Map<ClaimKey, List<RecordedFact<net.methanium.veiled.game.history.outcome.VictoryClaimEvidence>>> claims = new HashMap<>();
    private final Map<Long, List<RecordedFact<net.methanium.veiled.game.mechanics.death.model.DeathRecord>>> deathsByBatch = new HashMap<>();
    private final Map<UUID, List<RecordedFact<ExecutionRecord>>> executionsByPlayer = new HashMap<>();
    private final List<RecordedFact<net.methanium.veiled.game.history.outcome.WinSuppressionRecord>> suppressions = new java.util.ArrayList<>();
    private long outcomeId;
    private final Map<String, String> abilityNames;
    private final Map<Long, net.methanium.veiled.game.participant.admin.AdminRoleChangeRecord> adminRoleChanges = new HashMap<>();
    private final Map<ActionExecutionId, Long> adminExecutions = new HashMap<>();
    public Optional<net.methanium.veiled.game.history.action.AdminDecisionAccepted> adminExecution(ActionExecutionId execution) {
        Long accepted = adminExecutions.get(execution);
        var fact = accepted == null ? null : fact(accepted).orElse(null);
        return fact != null && fact.value() instanceof net.methanium.veiled.game.history.action.AdminDecisionAccepted value
            ? Optional.of(value) : Optional.empty();
    }
    public Optional<net.methanium.veiled.game.participant.admin.AdminRoleChangeRecord> adminRoleChange(long factId) {
        return Optional.ofNullable(adminRoleChanges.get(factId));
    }

    public RecapFactIndex(FinalFactIndex index, ContentCatalog content) {
        this(index.timeline(), index::fact, abilityNames(content));
    }

    public static Map<String, String> abilityNames(ContentCatalog content) {
        return content.abilities().values().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
            net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition::id,
            net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition::nameTranslationKey));
    }

    public String abilityName(String id) { return abilityNames.get(id); }

    public RecapFactIndex(List<RecordedFact<?>> facts) {
        this(facts, Map.of());
    }

    public RecapFactIndex(List<RecordedFact<?>> facts, Map<String, String> abilityNames) {
        this(facts, id -> {
            int low = 0, high = facts.size() - 1;
            while (low <= high) {
                int middle = (low + high) >>> 1;
                var fact = facts.get(middle);
                if (fact.id() == id) return Optional.of(fact);
                if (fact.id() < id) low = middle + 1;
                else high = middle - 1;
            }
            return Optional.empty();
        }, abilityNames);
    }

    public RecapFactIndex(List<RecordedFact<?>> facts,
            java.util.function.LongFunction<Optional<RecordedFact<?>>> lookup, Map<String, String> abilityNames) {
        this.lookup = lookup;
        this.facts = facts;
        this.abilityNames = abilityNames;
        for (var fact : this.facts) {
            if (fact.value() instanceof net.methanium.veiled.game.history.action.AdminDecisionExecution cause)
                adminExecutions.put(cause.executionId(), cause.acceptedFactId());
            if (fact.value() instanceof net.methanium.veiled.game.participant.admin.AdminRoleChangeRecord cause
                    && adminRoleChanges.putIfAbsent(cause.roleChangeFactId(), cause) != null)
                throw new IllegalArgumentException("Duplicate administrative role cause");
            if (fact.value() instanceof net.methanium.veiled.game.history.outcome.VictoryClaimEvidence evidence)
                claims.computeIfAbsent(new ClaimKey(evidence.ruleId(), evidence.owner(), evidence.ownerGeneration()), ignored -> new java.util.ArrayList<>())
                    .add(new RecordedFact<>(fact.id(), fact.context(), evidence));
            if (fact.value() instanceof net.methanium.veiled.game.mechanics.death.model.DeathRecord death)
                deathsByBatch.computeIfAbsent(death.batchId(), ignored -> new java.util.ArrayList<>()).add(new RecordedFact<>(fact.id(), fact.context(), death));
            if (fact.value() instanceof ExecutionRecord execution)
                executionsByPlayer.computeIfAbsent(execution.player(), ignored -> new java.util.ArrayList<>()).add(new RecordedFact<>(fact.id(), fact.context(), execution));
            if (fact.value() instanceof net.methanium.veiled.game.history.outcome.WinSuppressionRecord suppression)
                suppressions.add(new RecordedFact<>(fact.id(), fact.context(), suppression));
            if (fact.value() instanceof net.methanium.veiled.game.history.meeting.NominationRecord nomination)
                nominations.put(new net.methanium.veiled.game.history.meeting.BallotRef(nomination.round(), nomination.nominationId()), fact.id());
            if (fact.value() instanceof BallotCheckpointRecord checkpoint)
                checkpoints.put(checkpoint.nominationId(), new RecordedFact<>(fact.id(), fact.context(), checkpoint));
            if (fact.value() instanceof BallotCloseRecord close)
                closes.put(close.nominationId(), new RecordedFact<>(fact.id(), fact.context(), close));
            if (fact.value() instanceof net.methanium.veiled.game.history.meeting.VoteOutcomeRecord outcome)
                voteOutcomes.put(outcome.nominationId(), new RecordedFact<>(fact.id(), fact.context(), outcome));
            if (fact.value() instanceof AbilityDecisionRecord decision && decision.executionId() != null)
                decisions.putIfAbsent(decision.executionId(), fact);
            if (fact.value() instanceof DeferredChoiceCommitted commitment)
                decisions.putIfAbsent(commitment.executionId(), fact);
            if (fact.value() instanceof ActionResolutionRecord resolution && resolution.executionId() != null) {
                resolutions.put(resolution.executionId(), fact);
                resolution.committedEffectFactIds().forEach(id -> effects.computeIfAbsent(id, ignored -> new HashSet<>()).add(resolution.executionId()));
            }
            if (fact.value() instanceof VoteLockedRecord vote)
                lockedVotes.computeIfAbsent(vote.nominationId(), ignored -> new HashMap<>()).put(vote.voter(), vote);
            if (fact.value() instanceof ObservationDeliveryRecord delivery && delivery.generationFactId() != 0)
                deliveredGenerations.add(delivery.generationFactId());
            if (fact.value() instanceof ExecutionRecord execution && execution.died())
                executionDeaths.add(new ExecutionDeath(execution.player(), execution.deathBatchId()));
            if (fact.value() instanceof MatchOutcomeRecord && outcomeId == 0) outcomeId = fact.id();
        }
    }

    public List<RecordedFact<?>> facts() { return facts; }
    public List<RecordedFact<net.methanium.veiled.game.history.outcome.VictoryClaimEvidence>> claimEvidence(net.methanium.veiled.game.mechanics.win.model.WinClaim claim, long through) {
        return claims.getOrDefault(new ClaimKey(claim.ruleId(), claim.owner(), claim.ownerIdentity() == null ? -1 : claim.ownerIdentity().roleGeneration()), List.of())
            .stream().filter(fact -> fact.id() <= through).toList();
    }
    public List<RecordedFact<net.methanium.veiled.game.mechanics.death.model.DeathRecord>> deaths(long batch) { return List.copyOf(deathsByBatch.getOrDefault(batch, List.of())); }
    public List<RecordedFact<ExecutionRecord>> executions(UUID player) { return List.copyOf(executionsByPlayer.getOrDefault(player, List.of())); }
    public List<RecordedFact<net.methanium.veiled.game.history.outcome.WinSuppressionRecord>> suppressions() { return List.copyOf(suppressions); }
    public Optional<RecordedFact<?>> fact(long id) { return lookup.apply(id); }
    public Optional<RecordedFact<BallotCheckpointRecord>> checkpoint(long id) { return Optional.ofNullable(checkpoints.get(id)); }
    public Optional<RecordedFact<BallotCloseRecord>> close(long id) { return Optional.ofNullable(closes.get(id)); }
    public Optional<RecordedFact<net.methanium.veiled.game.history.meeting.VoteOutcomeRecord>> voteOutcome(long id) { return Optional.ofNullable(voteOutcomes.get(id)); }
    public Optional<Long> executionBallotFactId(ExecutionRecord execution) {
        return Optional.ofNullable(nominations.get(execution.origin().ballot()));
    }

    public boolean isExecutionDeath(UUID player, long batch) { return executionDeaths.contains(new ExecutionDeath(player, batch)); }
    public long outcomeId() { return outcomeId; }
    public Optional<RecordedFact<?>> decision(ActionExecutionId id) { return Optional.ofNullable(decisions.get(id)); }
    public Optional<RecordedFact<?>> resolution(ActionExecutionId id) { return Optional.ofNullable(resolutions.get(id)); }
    public ActionExecutionId effectExecution(long id) {
        var owners = effects.get(id);
        return owners != null && owners.size() == 1 ? owners.iterator().next() : null;
    }
    public VoteLockedRecord lockedVote(long nomination, UUID voter) {
        return lockedVotes.getOrDefault(nomination, Map.of()).get(voter);
    }
    public boolean wasDelivered(long generationId) { return deliveredGenerations.contains(generationId); }
}
