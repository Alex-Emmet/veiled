package net.methanium.veiled.game.mechanics.death.model;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.stream.Collectors;

import net.methanium.veiled.game.history.life.ExecutionOrigin;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;

public record DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources,
        boolean replaceable, List<LethalAttempt> attempts, SuccessionCause successionCause,
        java.util.Set<net.methanium.veiled.game.history.action.ActionExecutionId> executionIds, List<Long> contributionOrdinals,
        ExecutionOrigin executionOrigin) {
    public DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources, boolean replaceable,
            List<LethalAttempt> attempts, SuccessionCause successionCause,
            java.util.Set<net.methanium.veiled.game.history.action.ActionExecutionId> executionIds, List<Long> contributionOrdinals) {
        this(victim, cause, sources, replaceable, attempts, successionCause, executionIds, contributionOrdinals, null);
    }

    public static DeathRequest execution(UUID victim, ExecutionOrigin origin, boolean replaceable) {
        return new DeathRequest(victim, DeathCause.EXECUTION, List.of(), replaceable,
            List.of(), null, java.util.Set.of(), List.of(), origin);
    }

    public DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources, boolean replaceable,
            List<LethalAttempt> attempts, SuccessionCause successionCause,
            java.util.Set<net.methanium.veiled.game.history.action.ActionExecutionId> executionIds) {
        this(victim, cause, sources, replaceable, attempts, successionCause, executionIds, List.of());
    }
    public DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources, boolean replaceable,
            List<LethalAttempt> attempts, SuccessionCause successionCause) {
        this(victim, cause, sources, replaceable, attempts, successionCause, attempts.stream().map(LethalAttempt::executionId)
            .filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet()));
    }
    public DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources, boolean replaceable, List<LethalAttempt> attempts) {
        this(victim, cause, sources, replaceable, attempts, null);
    }
    public DeathRequest {
        if ((cause == DeathCause.EXECUTION) != (executionOrigin != null))
            throw new IllegalArgumentException("Execution origin must match the death cause");
        sources = List.copyOf(sources);
        attempts = List.copyOf(attempts);
        executionIds = java.util.Set.copyOf(executionIds);
        contributionOrdinals = List.copyOf(contributionOrdinals);
        if (!contributionOrdinals.isEmpty() && contributionOrdinals.size() != attempts.size())
            throw new IllegalArgumentException("Contribution ordinals must match attempts");
    }

    public DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources, boolean replaceable) {
        this(victim, cause, sources, replaceable, List.of());
    }

    public DeathRequest merge(DeathRequest other) {
        if (!victim.equals(other.victim)) throw new IllegalArgumentException("Cannot merge different victims");
        if (!Objects.equals(executionOrigin, other.executionOrigin))
            throw new IllegalArgumentException("Cannot merge different execution origins");
        return new DeathRequest(victim, cause,
            Stream.concat(sources.stream(), other.sources.stream()).toList(),
            replaceable && other.replaceable,
            Stream.concat(attempts.stream(), other.attempts.stream()).toList(),
            successionCause == null ? other.successionCause : successionCause,
            Stream.concat(executionIds.stream(), other.executionIds.stream()).collect(Collectors.toUnmodifiableSet()),
            mergedOrdinals(other), executionOrigin);
    }

    private List<Long> mergedOrdinals(DeathRequest other) {
        if (attempts.isEmpty()) return other.contributionOrdinals;
        if (other.attempts.isEmpty()) return contributionOrdinals;
        if (contributionOrdinals.isEmpty() || other.contributionOrdinals.isEmpty()) return List.of();
        return Stream.concat(contributionOrdinals.stream(), other.contributionOrdinals.stream()).toList();
    }

    public DeathRequest onlyFirstAttempt() {
        return attempts.isEmpty() ? this : subset(0, 1);
    }

    public DeathRequest remainingAttempts() {
        return attempts.size() < 2 ? null : subset(1, attempts.size());
    }

    public DeathRequest withoutAttempt(LethalAttempt excluded) {
        var retained = IntStream.range(0, attempts.size()).filter(index -> !attempts.get(index).equals(excluded)).boxed().toList();
        return retained.isEmpty() ? null : subset(retained, retained.stream()
            .allMatch(index -> attempts.get(index).policy().replaceable()));
    }

    private DeathRequest subset(int from, int to) {
        return subset(IntStream.range(from, to).boxed().toList(), replaceable);
    }

    private DeathRequest subset(List<Integer> indices, boolean selectedReplaceable) {
        var selected = indices.stream().map(attempts::get).toList();
        var ordinals = contributionOrdinals.isEmpty() ? List.<Long>of() : indices.stream().map(contributionOrdinals::get).toList();
        var selectedIds = new java.util.LinkedHashSet<>(executionIds);
        attempts.stream().map(LethalAttempt::executionId).forEach(selectedIds::remove);
        selected.stream().map(LethalAttempt::executionId).filter(Objects::nonNull).forEach(selectedIds::add);
        return new DeathRequest(victim, cause, selected.stream().map(attempt -> new DeathSource(attempt.source(), attempt.abilityId(),
            attempt.attackKind(), attempt.sourceRole().team(), attempt.sourceRole().archetype())).toList(),
            selectedReplaceable, selected, successionCause, selectedIds, ordinals, executionOrigin);
    }

    public DeathRequest withSuccessionCause(SuccessionCause value) {
        return new DeathRequest(victim, cause, sources, replaceable, attempts, value, executionIds, contributionOrdinals, executionOrigin);
    }
    public DeathRequest withExecutionIds(java.util.Set<net.methanium.veiled.game.history.action.ActionExecutionId> ids) {
        return new DeathRequest(victim, cause, sources, replaceable, attempts, successionCause,
            Stream.concat(executionIds.stream(), ids.stream()).collect(Collectors.toUnmodifiableSet()), contributionOrdinals, executionOrigin);
    }

    public DeathRequest retarget(UUID target, SuccessionCause succession) {
        return new DeathRequest(target, cause, sources, replaceable, attempts, succession, executionIds, contributionOrdinals, executionOrigin);
    }


}
