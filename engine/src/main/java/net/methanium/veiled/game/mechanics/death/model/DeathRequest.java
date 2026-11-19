package net.methanium.veiled.game.mechanics.death.model;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;

public record DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources,
        boolean replaceable, List<LethalAttempt> attempts, SuccessionCause successionCause,
        java.util.Set<net.methanium.veiled.game.history.action.ActionExecutionId> executionIds, List<Long> contributionOrdinals) {
    public DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources, boolean replaceable,
            List<LethalAttempt> attempts, SuccessionCause successionCause,
            java.util.Set<net.methanium.veiled.game.history.action.ActionExecutionId> executionIds) {
        this(victim, cause, sources, replaceable, attempts, successionCause, executionIds, List.of());
    }
    public DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources, boolean replaceable,
            List<LethalAttempt> attempts, SuccessionCause successionCause) {
        this(victim, cause, sources, replaceable, attempts, successionCause, attempts.stream().map(LethalAttempt::executionId)
            .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toUnmodifiableSet()));
    }
    public DeathRequest(UUID victim, DeathCause cause, List<DeathSource> sources, boolean replaceable, List<LethalAttempt> attempts) {
        this(victim, cause, sources, replaceable, attempts, null);
    }
    public DeathRequest {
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
        return new DeathRequest(victim, cause,
            java.util.stream.Stream.concat(sources.stream(), other.sources.stream()).toList(),
            replaceable && other.replaceable,
            java.util.stream.Stream.concat(attempts.stream(), other.attempts.stream()).toList(),
            successionCause == null ? other.successionCause : successionCause,
            java.util.stream.Stream.concat(executionIds.stream(), other.executionIds.stream()).collect(java.util.stream.Collectors.toUnmodifiableSet()),
            contributionOrdinals.isEmpty() || other.contributionOrdinals.isEmpty() ? List.of()
                : java.util.stream.Stream.concat(contributionOrdinals.stream(), other.contributionOrdinals.stream()).toList());
    }

    public DeathRequest onlyFirstAttempt() {
        return attempts.isEmpty() ? this : subset(0, 1);
    }

    public DeathRequest remainingAttempts() {
        return attempts.size() < 2 ? null : subset(1, attempts.size());
    }

    private DeathRequest subset(int from, int to) {
        var selected = attempts.subList(from, to);
        var ordinals = contributionOrdinals.isEmpty() ? List.<Long>of() : contributionOrdinals.subList(from, to);
        return new DeathRequest(victim, cause, selected.stream().map(attempt -> new DeathSource(attempt.source(), attempt.abilityId(),
            attempt.attackKind(), attempt.sourceRole().team(), attempt.sourceRole().archetype())).toList(), replaceable, selected, successionCause,
            selected.stream().map(LethalAttempt::executionId).filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toUnmodifiableSet()), ordinals);
    }

    public DeathRequest withSuccessionCause(SuccessionCause value) {
        return new DeathRequest(victim, cause, sources, replaceable, attempts, value, executionIds, contributionOrdinals);
    }
    public DeathRequest withExecutionIds(java.util.Set<net.methanium.veiled.game.history.action.ActionExecutionId> ids) {
        return new DeathRequest(victim, cause, sources, replaceable, attempts, successionCause,
            java.util.stream.Stream.concat(executionIds.stream(), ids.stream()).collect(java.util.stream.Collectors.toUnmodifiableSet()), contributionOrdinals);
    }

    public DeathRequest retarget(UUID target, SuccessionCause succession) {
        return new DeathRequest(target, cause, sources, replaceable, attempts, succession, executionIds, contributionOrdinals);
    }


}
