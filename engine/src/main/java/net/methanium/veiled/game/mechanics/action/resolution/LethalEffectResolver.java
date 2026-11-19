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

    List<GameEvent> resolveLethalBatch(List<AbilityResolution> results, DeathCause cause,
            Map<java.util.UUID, LethalAttempt.SourceRole> sourceRoles) {
        List<GameEvent> events = new ArrayList<>();
        List<ProtectionEffect> protections = new ArrayList<>();
        List<LethalRedirectEffect> redirects = new ArrayList<>();
        for (AbilityResolution result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
            for (ProtectionEffect protection : result.effects().protections()) {
                protections.add(protection);
                result.effects().applied();
                if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                    session.ledger().protection(session.factContext(), new NightProtectionRecord(session.round(),
                        session.currentTick(), result.intent().actorId(), result.ability().instanceId(),
                        result.ability().definition().id(), protection.target(), protection.scope()));
                }
            }
            redirects.addAll(result.effects().lethalRedirects());
            if (!result.effects().lethalRedirects().isEmpty()) result.effects().applied();
            }
        }
        Map<UUID, List<PendingLethal>> grouped = new java.util.LinkedHashMap<>();
        Map<Long, AbilityResolution> contributionOwners = new java.util.HashMap<>();
        long ordinal = 0;
        if (session.phase() == MatchPhase.NIGHT_RESOLUTION && cause == DeathCause.NIGHT_KILL) {
            for (var attempt : session.selectedRoles().takeRetaliations()) {
                session.ledger().lethalAttempt(session.factContext(), new NightLethalAttemptRecord(session.round(),
                    session.currentTick(), attempt.source(), java.util.UUID.nameUUIDFromBytes(attempt.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    attempt.abilityId(), attempt.target(), attempt.attackKind(), attempt.sourceRole().team(), attempt.sourceRole().archetype()));
                var routed = routeAttempt(new PendingLethal(ordinal++, attempt), cause, protections, redirects, contributionOwners);
                if (routed != null) grouped.computeIfAbsent(routed.victim(), victim -> new ArrayList<>()).add(routed.attempt());
            }
        }
        if (session.phase() == MatchPhase.NIGHT_RESOLUTION && cause == DeathCause.NIGHT_KILL) {
            for (var effect : session.committedEffects().takeDueLethals(session.round(),
                    net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep.PROTECTION_AND_LETHAL)) {
                var source = effect.source();
                LethalAttempt attempt = new LethalAttempt(source.actor(), effect.target(), source.abilityId(),
                    effect.attackKind(), effect.policy(), new LethalAttempt.SourceRole(source.roleId(), source.team(), source.archetype()));
                RoutedAttempt routed = routeAttempt(new PendingLethal(ordinal++, attempt), cause, protections, redirects, contributionOwners);
                if (routed != null) grouped.computeIfAbsent(routed.victim(), ignored -> new ArrayList<>()).add(routed.attempt());
                session.ledger().lethalAttempt(session.factContext(), new NightLethalAttemptRecord(session.round(),
                    session.currentTick(), source.actor(), source.abilityInstanceId(), source.abilityId(),
                    effect.target(), effect.attackKind(), source.team(), source.archetype()));
                session.audit("lethal_attempt", source.actor() + ":" + effect.target() + ":" + effect.attackKind());
            }
        }
        Map<net.methanium.veiled.game.history.action.ActionExecutionId, AbilityResolution> owners = new java.util.HashMap<>();
        for (AbilityResolution result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
            for (LethalAttempt emitted : result.effects().lethalAttempts()) {
                LethalAttempt attempt = (emitted.sourceRole() == null
                    ? emitted.withSourceRole(sourceRoles.get(emitted.source())) : emitted).withExecutionId(result.executionId());
                owners.put(result.executionId(), result);
                if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                    session.ledger().lethalAttempt(session.factContext(), new NightLethalAttemptRecord(session.round(),
                        session.currentTick(), attempt.source(), result.ability().instanceId(),
                        attempt.abilityId(), attempt.target(), attempt.attackKind(),
                        attempt.sourceRole().team(), attempt.sourceRole().archetype()));
                }
                session.audit("lethal_attempt", attempt.source() + ":" + attempt.target() + ":" + attempt.attackKind());
                if (attempt.attackKind() == net.methanium.veiled.game.mechanics.death.model.AttackKind.DEMON_NIGHT_KILL
                        && attempt.sourceRole().team()
                            != net.methanium.veiled.game.content.role.definition.Team.BAD) {
                    throw new IllegalStateException("Instigator night kill used by non-Bad role " + attempt.source());
                }
                var pending = new PendingLethal(ordinal++, attempt);
                contributionOwners.put(pending.ordinal(), result);
                RoutedAttempt routed = routeAttempt(pending, cause, protections, redirects, contributionOwners);
                if (routed != null) {
                    grouped.computeIfAbsent(routed.victim(), victim -> new ArrayList<>()).add(routed.attempt());
                }
            }
            }
        }
        List<DeathRequest> requests = new ArrayList<>();
        for (var entry : grouped.entrySet()) {
            DeathRequest resolved = resolveLethalChain(entry.getKey(), entry.getValue(), cause, protections, contributionOwners);
            if (resolved != null) requests.add(resolved);
        }
        if (!requests.isEmpty()) {
            var finalRequests = session.deaths().replaceFinalLethal(requests, events);
            var records = session.deaths().finalizeResolved(finalRequests);
            for (var record : records) {
                var fact = session.ledger().timeline().stream().filter(entry -> entry.value() == record).findFirst().orElseThrow();
                for (var request : finalRequests) {
                    if (!request.victim().equals(record.victim())) continue;
                    for (var executionId : request.executionIds()) {
                        var owner = owners.get(executionId);
                        if (owner != null) {
                            owner.effects().committedFact(fact.id());
                            owner.effects().applied();
                        }
                    }
                }
            }
            events.addAll(net.methanium.veiled.game.mechanics.event.GameEvents.forDeaths(records));
        }
        if (session.phase() == MatchPhase.NIGHT_RESOLUTION && cause == DeathCause.NIGHT_KILL) {
            session.statuses().expireAfterNightStep(session.round(),
                net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep.PROTECTION_AND_LETHAL);
        }
        if (session.phase() == MatchPhase.NIGHT_RESOLUTION && cause == DeathCause.NIGHT_KILL)
            session.selectedRoles().reactToAttacks();
        return events;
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
            List<ProtectionEffect> protections, List<LethalRedirectEffect> redirects, Map<Long, AbilityResolution> owners) {
        UUID victim = pending.attempt().target();
        Set<UUID> visited = new LinkedHashSet<>();
        while (true) {
            if (!session.player(victim).alive()) return null;
            visited.add(victim);
            if (survivingAgainstDefenses(victim, List.of(pending), cause, protections, owners).isEmpty()) return null;
            UUID currentVictim = victim;
            LethalAttempt currentAttempt = pending.attempt();
            LethalRedirectEffect redirect = redirects.stream()
                .filter(effect -> effect.matches(cause, currentAttempt, currentVictim))
                .sorted(java.util.Comparator.comparingInt((LethalRedirectEffect effect) -> session.player(effect.source()).seatIndex())
                    .thenComparing(effect -> effect.source().toString()).thenComparing(LethalRedirectEffect::abilityId))
                .findFirst().orElse(null);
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
            DeathCause batchCause, List<ProtectionEffect> protections, Map<Long, AbilityResolution> owners) {
        GamePlayer target = session.player(victim);
        if (!target.alive()) return List.of();
        List<PendingLethal> surviving = new ArrayList<>();
        for (PendingLethal pending : attempts) {
            LethalAttempt attempt = pending.attempt();
            boolean protectedTarget = !attempt.policy().ignoresProtection() && protections.stream()
                .anyMatch(protection -> protection.target().equals(victim) && protection.blocks(batchCause, attempt));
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
            DeathCause batchCause, List<ProtectionEffect> protections, Map<Long, AbilityResolution> owners) {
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
