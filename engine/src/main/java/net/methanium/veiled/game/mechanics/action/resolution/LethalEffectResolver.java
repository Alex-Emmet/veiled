package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalRedirectEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.ProtectionEffect;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.history.life.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.life.NightProtectionRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.DeathSource;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.rules.LethalImmunityContext;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.history.action.ActionExecutionId;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.participant.player.GamePlayer;

final class LethalEffectResolver {
    private final GameSession session;

    LethalEffectResolver(GameSession session) {
        this.session = session;
    }

    void applyExecutions(List<AbilityResolution> results, List<GameEvent> events) {
        for (AbilityResolution result : results) {
            for (ExecutionEffect execution : result.effects().executions()) {
                var resolved = session.execution().execute(execution);
                result.effects().applied();
                events.addAll(net.methanium.veiled.game.mechanics.event.GameEvents.forDeaths(resolved.deaths()));
            }
        }
    }

    ExactWork<Void> beginLethalBatch(List<AbilityResolution> results, DeathCause cause,
            Map<UUID, LethalAttempt.SourceRole> sourceRoles, List<GameEvent> events) {
        boolean nightKill = session.phase() == MatchPhase.NIGHT_RESOLUTION && cause == DeathCause.NIGHT_KILL;
        if (results.isEmpty() && !nightKill) return ExactWork.completed(null);

        var batch = new LethalBatch(cause, sourceRoles);
        return ExactWork.forEach(results, batch::collectDefenses)
            .then(ignored -> {
                if (!nightKill) return ExactWork.completed(null);
                return ExactWork.forEach(session.selectedRoles().takeRetaliations(), batch::routeRetaliation)
                    .then(routed -> ExactWork.forEach(session.committedEffects().takeDueLethals(session.round(),
                        net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep.PROTECTION_AND_LETHAL),
                        batch::routeScheduled));
            })
            .then(ignored -> ExactWork.sequence(results, result ->
                ExactWork.forEach(result.effects().lethalAttempts(), emitted -> batch.routeEmitted(result, emitted))))
            .then(ignored -> ExactWork.forEach(batch.grouped.entrySet(), batch::resolveVictim))
            .then(ignored -> batch.beginFinalizeDeaths(events, nightKill));
    }

    private final class LethalBatch {
        private final DeathCause cause;
        private final Map<UUID, LethalAttempt.SourceRole> sourceRoles;
        private final Map<UUID, List<ProtectionEffect>> protections = new HashMap<>();
        private final Map<UUID, List<LethalRedirectEffect>> redirects = new HashMap<>();
        private final Map<UUID, List<PendingLethal>> grouped = new LinkedHashMap<>();
        private final Map<Long, AbilityResolution> contributionOwners = new HashMap<>();
        private final Map<ActionExecutionId, AbilityResolution> owners = new HashMap<>();
        private final List<DeathRequest> requests = new ArrayList<>();
        private long ordinal;

        private LethalBatch(DeathCause cause, Map<UUID, LethalAttempt.SourceRole> sourceRoles) {
            this.cause = cause;
            this.sourceRoles = sourceRoles;
        }

        private void collectDefenses(AbilityResolution result) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
                for (var protection : result.effects().protections()) {
                    protections.computeIfAbsent(protection.target(), key -> new ArrayList<>()).add(protection);
                    result.effects().applied();
                    if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                        session.ledger().protection(session.factContext(), new NightProtectionRecord(session.round(),
                            session.currentTick(), result.intent().actorId(), result.ability().instanceId(),
                            result.ability().definition().id(), protection.target(), protection.scope()));
                    }
                }
                for (var redirect : result.effects().lethalRedirects()) {
                    redirects.computeIfAbsent(redirect.protectedTarget(), key -> new ArrayList<>()).add(redirect);
                    result.effects().applied();
                }
            }
        }

        private void routeRetaliation(LethalAttempt attempt) {
            var instance = UUID.nameUUIDFromBytes(attempt.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            route(new PendingLethal(ordinal++, recordLethalAttempt(attempt, instance)));
        }

        private void routeScheduled(net.methanium.veiled.game.mechanics.effect.ScheduledLethalEffect effect) {
            var source = effect.source();
            var attempt = new LethalAttempt(source.actor(), effect.target(), source.abilityId(), effect.attackKind(),
                effect.policy(), new LethalAttempt.SourceRole(source.roleId(), source.team(), source.archetype()), source.executionId());
            route(new PendingLethal(ordinal++, recordLethalAttempt(attempt, source.abilityInstanceId())));
            session.audit("lethal_attempt", source.actor() + ":" + effect.target() + ":" + effect.attackKind());
        }

        private void routeEmitted(AbilityResolution result, LethalAttempt emitted) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
                var attempt = (emitted.sourceRole() == null
                    ? emitted.withSourceRole(sourceRoles.get(emitted.source())) : emitted).withExecutionId(result.executionId());
                owners.put(result.executionId(), result);
                if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                    attempt = recordLethalAttempt(attempt, result.ability().instanceId());
                }
                session.audit("lethal_attempt", attempt.source() + ":" + attempt.target() + ":" + attempt.attackKind());
                if (attempt.attackKind() == AttackKind.DEMON_NIGHT_KILL
                        && attempt.sourceRole().team() != net.methanium.veiled.game.content.role.definition.Team.BAD) {
                    throw new IllegalStateException("Instigator night kill used by non-Bad role " + attempt.source());
                }
                var pending = new PendingLethal(ordinal++, attempt);
                contributionOwners.put(pending.ordinal(), result);
                route(pending);
            }
        }

        private void route(PendingLethal pending) {
            var routed = routeAttempt(pending, cause, protections, redirects, contributionOwners);
            if (routed != null) grouped.computeIfAbsent(routed.victim(), victim -> new ArrayList<>()).add(routed.attempt());
        }

        private void resolveVictim(Map.Entry<UUID, List<PendingLethal>> entry) {
            var resolved = resolveLethalChain(entry.getKey(), entry.getValue(), cause, protections, contributionOwners);
            if (resolved != null) requests.add(resolved);
        }

        private ExactWork<Void> beginFinalizeDeaths(List<GameEvent> events, boolean nightKill) {
            if (requests.isEmpty() && !nightKill) return ExactWork.completed(null);

            return session.deaths().beginFinalLethal(requests, events, (request, factId) -> {
                for (var executionId : request.executionIds()) {
                    var owner = owners.get(executionId);
                    if (owner != null) {
                        owner.effects().committedFact(factId);
                        owner.effects().applied();
                    }
                }
            }, records -> {
                events.addAll(net.methanium.veiled.game.mechanics.event.GameEvents.forDeaths(records));
                if (nightKill) {
                    session.statuses().expireAfterNightStep(session.round(),
                        net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep.PROTECTION_AND_LETHAL);
                    session.selectedRoles().reactToAttacks();
                }
            });
        }
    }

    private LethalAttempt recordLethalAttempt(LethalAttempt attempt, UUID abilityInstance) {
        var fact = session.ledger().lethalAttempt(session.factContext(), new NightLethalAttemptRecord(session.round(),
            session.currentTick(), attempt.source(), abilityInstance, attempt.abilityId(), attempt.target(),
            attempt.attackKind(), attempt.sourceRole().team(), attempt.sourceRole().archetype()));
        return attempt.withFactId(fact.id());
    }

    private record PendingLethal(long ordinal, LethalAttempt attempt) {
        PendingLethal targeting(UUID target) { return new PendingLethal(ordinal, attempt.targeting(target)); }
    }
    private record RoutedAttempt(UUID victim, PendingLethal attempt) {}

    private void recordReception(PendingLethal pending, UUID victim, Map<Long, AbilityResolution> owners) {
        var attempt = pending.attempt();
        var owner = owners.get(pending.ordinal());
        try (var ignored = owner == null ? null : session.ledger().captureFacts(owner.effects()::committedFact)) {
            session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.life.AttackReception(
                session.round(), attempt.source(), victim, attempt.abilityId(), attempt.attackKind(), attempt.executionId()));
        }
    }

    private RoutedAttempt routeAttempt(PendingLethal pending, DeathCause cause,
            Map<UUID, List<ProtectionEffect>> protections, Map<UUID, List<LethalRedirectEffect>> redirects,
            Map<Long, AbilityResolution> owners) {
        UUID victim = pending.attempt().target();
        Set<UUID> visited = new LinkedHashSet<>();
        while (true) {
            if (!session.player(victim).alive()) return null;
            visited.add(victim);
            if (survivingAgainstDefenses(victim, List.of(pending), cause, protections, owners).isEmpty()) return null;
            UUID currentVictim = victim;
            LethalAttempt currentAttempt = pending.attempt();
            LethalRedirectEffect redirect = redirects.getOrDefault(victim, List.of()).stream()
                .filter(effect -> effect.matches(cause, currentAttempt, currentVictim))
                .min(java.util.Comparator.comparingInt((LethalRedirectEffect effect) -> session.player(effect.source()).seatIndex())
                    .thenComparing(effect -> effect.source().toString()).thenComparing(LethalRedirectEffect::abilityId))
                .orElse(null);
            if (redirect == null) return new RoutedAttempt(victim, pending);
            UUID next = redirect.redirectTarget();
            if (visited.contains(next)) {
                session.audit("death_redirect_cycle", visited + " -> " + next);
                return new RoutedAttempt(victim, pending);
            }
            victim = next;
            pending = pending.targeting(victim);
        }
    }

    private List<PendingLethal> survivingAgainstDefenses(UUID victim, List<PendingLethal> attempts,
            DeathCause batchCause, Map<UUID, List<ProtectionEffect>> protections, Map<Long, AbilityResolution> owners) {
        GamePlayer target = session.player(victim);
        if (!target.alive()) return List.of();
        List<PendingLethal> surviving = new ArrayList<>();
        for (PendingLethal pending : attempts) {
            LethalAttempt attempt = pending.attempt();
            boolean protectedTarget = !attempt.policy().ignoresProtection() && protections.getOrDefault(victim, List.of()).stream()
                .anyMatch(protection -> protection.blocks(batchCause, attempt));
            boolean roleImmune = !protectedTarget && target.role().functionalDefinition().lethalImmunities().stream()
                .filter(binding -> binding.active(session, target))
                .anyMatch(binding -> binding.modifier().blocks(new LethalImmunityContext(session, target), attempt));
            boolean blocked = protectedTarget || !attempt.policy().ignoresImmunity() && (roleImmune
                || attempt.attackKind() == AttackKind.DEMON_NIGHT_KILL
                    && session.statuses().hasFlag(target, StatusFlag.NIGHT_KILL_IMMUNE));
            if (blocked) recordReception(pending, victim, owners);
            else surviving.add(pending);
        }
        return List.copyOf(surviving);
    }

    private DeathRequest deathRequest(UUID victim, List<PendingLethal> pending, DeathCause batchCause,
            boolean replaceable, net.methanium.veiled.game.mechanics.death.model.SuccessionCause succession) {
        var attempts = pending.stream().map(PendingLethal::attempt).toList();
        var executions = attempts.stream().map(LethalAttempt::executionId).filter(java.util.Objects::nonNull)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new DeathRequest(victim, deathCause(attempts, batchCause), attempts.stream()
            .map(attempt -> new DeathSource(attempt.source(), attempt.abilityId(), attempt.attackKind(),
                attempt.sourceRole().team(), attempt.sourceRole().archetype())).toList(), replaceable, attempts,
            succession, executions, pending.stream().map(PendingLethal::ordinal).toList());
    }

    private DeathRequest resolveLethalChain(UUID originalVictim, List<PendingLethal> originalAttempts,
            DeathCause batchCause, Map<UUID, List<ProtectionEffect>> protections, Map<Long, AbilityResolution> owners) {
        UUID victim = originalVictim;
        List<PendingLethal> attempts = List.copyOf(originalAttempts);
        Set<UUID> visited = new LinkedHashSet<>();
        boolean checkDefenses = false;
        net.methanium.veiled.game.mechanics.death.model.SuccessionCause succession = null;
        while (true) {
            if (!session.player(victim).alive()) return null;
            if (!visited.add(victim)) {
                session.audit("death_redirect_cycle", visited.toString());
                return null;
            }
            List<PendingLethal> surviving = checkDefenses
                ? survivingAgainstDefenses(victim, attempts, batchCause, protections, owners) : attempts;
            checkDefenses = true;
            if (surviving.isEmpty()) return null;
            boolean replaceable = surviving.stream().allMatch(attempt -> attempt.attempt().policy().replaceable());
            DeathRequest request = deathRequest(victim, surviving, batchCause, replaceable, succession);
            if (!replaceable) {
                for (var pending : surviving) recordReception(pending, victim, owners);
                return request;
            }
            var trace = session.deaths().interceptWithTrace(request);
            var byOrdinal = new java.util.HashMap<Long, PendingLethal>();
            for (var pending : surviving) byOrdinal.put(pending.ordinal(), pending);
            for (long ordinal : trace.terminalOrdinals()) recordReception(byOrdinal.get(ordinal), victim, owners);
            for (long ordinal : trace.deferredOrdinals()) recordReception(byOrdinal.get(ordinal), victim, owners);
            DeathRequest intercepted = trace.request();
            if (intercepted == null) return null;
            var remaining = new ArrayList<PendingLethal>();
            for (int index = 0; index < intercepted.attempts().size(); index++)
                remaining.add(new PendingLethal(intercepted.contributionOrdinals().get(index), intercepted.attempts().get(index)));
            if (intercepted.victim().equals(victim)) {
                for (var pending : remaining) recordReception(pending, victim, owners);
                return intercepted;
            }
            UUID redirectedVictim = intercepted.victim();
            if (visited.contains(redirectedVictim)) {
                session.audit("death_redirect_cycle", victim + " -> " + redirectedVictim);
                for (var pending : remaining) recordReception(pending, victim, owners);
                return deathRequest(victim, remaining, intercepted.cause(), true, succession);
            }
            session.audit("death_redirect", victim + " -> " + redirectedVictim);
            victim = redirectedVictim;
            succession = intercepted.successionCause();
            attempts = List.copyOf(remaining);
            batchCause = intercepted.cause();
        }
    }

    private DeathCause deathCause(List<LethalAttempt> attempts, DeathCause batchCause) {
        if (batchCause != DeathCause.NIGHT_KILL) return batchCause;
        return attempts.stream().allMatch(attempt -> attempt.attackKind()
                == net.methanium.veiled.game.mechanics.death.model.AttackKind.DEMON_NIGHT_KILL)
            ? DeathCause.NIGHT_KILL : DeathCause.ABILITY;
    }
}
