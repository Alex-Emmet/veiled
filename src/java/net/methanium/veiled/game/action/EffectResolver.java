package net.methanium.veiled.game.action;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.stream.Collectors;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.history.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.NightProtectionRecord;
import net.methanium.veiled.game.history.NightStatusApplicationRecord;
import net.methanium.veiled.game.death.DeathRequest;
import net.methanium.veiled.game.death.DeathSource;
import net.methanium.veiled.game.death.LethalImmunityContext;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.role.RoleModifierBinding;
import net.methanium.veiled.game.status.StatusFlag;

public final class EffectResolver {
    private final GameSession session;

    public EffectResolver(GameSession session) {
        this.session = session;
    }

    public EffectApplicationResult apply(List<AbilityResolution> results, DeathCause lethalCause) {
        List<GameEvent> events = new ArrayList<>();
        Map<java.util.UUID, LethalAttempt.SourceRole> sourceRoles = results.stream()
            .flatMap(result -> result.effects().lethalAttempts().stream())
            .map(LethalAttempt::source).distinct()
            .collect(Collectors.toMap(source -> source, source -> {
                var role = session.player(source).role().definition();
                return new LethalAttempt.SourceRole(role.id(), role.team(), role.archetype());
            }));
        removeStatuses(results);
        applyStatuses(results);
        applyNominationPlacementEffects(results);
        applyTransforms(results, events);
        applyRevivals(results, events);
        applyRoleMemory(results);
        applyKnowledge(results);
        applyExecutions(results, events);
        events.addAll(resolveLethalBatch(results, lethalCause, sourceRoles));
        deliverObservations(results);
        return new EffectApplicationResult(events);
    }

    private void removeStatuses(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (StatusRemoval removal : result.effects().statusRemovals()) {
                session.statuses().remove(session.player(removal.target()), removal.status(), removal.source());
            }
        }
    }

    private void applyNominationPlacementEffects(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (NominationPlacementEffect effect : result.effects().nominationPlacementEffects()) {
                session.meeting().applyPlacementEffect(effect);
            }
        }
    }

    private void applyStatuses(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (StatusApplication status : result.effects().statusApplications()) {
                session.statuses().apply(status);
                if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                    session.ledger().statusApplication(new NightStatusApplicationRecord(
                        session.round(), session.currentTick(), result.intent().actorId(),
                        result.ability().instanceId(), result.ability().definition().id(),
                        status.target(), status.status().id()));
                }
            }
        }
    }

    private void applyKnowledge(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (KnowledgeGrant grant : result.effects().knowledgeGrants()) {
                session.player(grant.recipient()).knowledge().add(grant.entry());
            }
        }
    }

    private void applyRoleMemory(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            boolean unreliableInformation = result.effects().unreliableInformationForced();
            for (RoleMemoryEffect effect : result.effects().roleMemoryEffects()) {
                switch (effect) {
                    case RoleMemoryEffect.Set<?> set -> applyRoleMemorySet(set);
                    case RoleMemoryEffect.Remove remove -> session.player(remove.target()).role().memory().remove(remove.key());
                }
            }
            for (RoleMemorySetEffect effect : result.effects().roleMemorySets()) {
                if (!unreliableInformation || effect.policy() == RoleMemoryEffectPolicy.ALWAYS) {
                    setMemory(session.player(effect.target()).role().memory(), effect);
                }
            }
            for (RoleMemoryRemoveEffect effect : result.effects().roleMemoryRemovals()) {
                if (!unreliableInformation || effect.policy() == RoleMemoryEffectPolicy.ALWAYS) {
                    session.player(effect.target()).role().memory().remove(effect.key());
                }
            }
            for (AbilityMemoryEffect effect : result.effects().abilityMemoryEffects()) {
                var ability = session.findAbility(session.player(effect.owner()), effect.abilityInstanceId());
                switch (effect) {
                    case AbilityMemoryEffect.Set<?> set -> setAbilityMemory(ability.memory(), set);
                    case AbilityMemoryEffect.Remove remove -> ability.memory().remove(remove.key());
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void setAbilityMemory(net.methanium.veiled.game.memory.RuntimeMemory memory,
            AbilityMemoryEffect.Set<?> effect) {
        var typed = (AbilityMemoryEffect.Set<T>) effect;
        memory.set(typed.key(), typed.value());
    }

    private <T> void applyRoleMemorySet(RoleMemoryEffect.Set<T> effect) {
        session.player(effect.target()).role().memory().set(effect.key(), effect.value());
    }

    @SuppressWarnings("unchecked")
    private static <T> void setMemory(net.methanium.veiled.game.memory.RuntimeMemory memory, RoleMemorySetEffect effect) {
        var key = (net.methanium.veiled.game.memory.MemoryKey<T>) effect.key();
        memory.set(key, key.type().cast(effect.value()));
    }

    private void applyTransforms(List<AbilityResolution> results, List<GameEvent> events) {
        for (AbilityResolution result : results) {
            for (RoleTransformEffect transform : result.effects().transformations()) {
                events.add(session.roles().transform(transform.target(), session.content().role(transform.newRoleId())));
            }
        }
    }

    private void applyRevivals(List<AbilityResolution> results, List<GameEvent> events) {
        for (AbilityResolution result : results) {
            for (ReviveEffect revive : result.effects().revivals()) {
                session.life().revive(revive.target()).ifPresent(events::add);
            }
        }
    }

    private void applyExecutions(List<AbilityResolution> results, List<GameEvent> events) {
        for (AbilityResolution result : results) {
            for (ExecutionEffect execution : result.effects().executions()) {
                session.execution().execute(execution).forEach(death -> events.add(new GameEvent.PlayerDied(death)));
            }
        }
    }

    private List<GameEvent> resolveLethalBatch(List<AbilityResolution> results, DeathCause cause,
            Map<java.util.UUID, LethalAttempt.SourceRole> sourceRoles) {
        List<GameEvent> events = new ArrayList<>();
        List<ProtectionEffect> protections = new ArrayList<>();
        for (AbilityResolution result : results) {
            for (ProtectionEffect protection : result.effects().protections()) {
                protections.add(protection);
                if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                    session.ledger().protection(new NightProtectionRecord(session.round(),
                        session.currentTick(), result.intent().actorId(), result.ability().instanceId(),
                        result.ability().definition().id(), protection.target(), protection.blockedKinds()));
                }
            }
        }
        Map<java.util.UUID, List<LethalAttempt>> grouped = new java.util.LinkedHashMap<>();
        for (AbilityResolution result : results) {
            for (LethalAttempt emitted : result.effects().lethalAttempts()) {
                LethalAttempt attempt = emitted.sourceRole() == null
                    ? emitted.withSourceRole(sourceRoles.get(emitted.source())) : emitted;
                if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                    session.ledger().lethalAttempt(new NightLethalAttemptRecord(session.round(),
                        session.currentTick(), attempt.source(), result.ability().instanceId(),
                        attempt.abilityId(), attempt.target(), attempt.attackKind(),
                        attempt.sourceRole().team(), attempt.sourceRole().archetype()));
                }
                session.audit("lethal_attempt", attempt.source() + ":" + attempt.target() + ":" + attempt.attackKind());
                if (attempt.attackKind() == net.methanium.veiled.game.death.AttackKind.DEMON_NIGHT_KILL
                        && attempt.sourceRole().team()
                            != net.methanium.veiled.game.role.Team.BAD) {
                    throw new IllegalStateException("Instigator night kill used by non-Bad role " + attempt.source());
                }
                grouped.computeIfAbsent(attempt.target(), ignored -> new ArrayList<>()).add(attempt);
            }
        }
        List<DeathRequest> requests = new ArrayList<>();
        for (var entry : grouped.entrySet()) {
            List<LethalAttempt> initialAttempts = entry.getValue();
            DeathRequest pending = new DeathRequest(entry.getKey(), deathCause(initialAttempts, cause),
                initialAttempts.stream().map(attempt -> new DeathSource(attempt.source(), attempt.abilityId(),
                    attempt.attackKind(), attempt.sourceRole().team(), attempt.sourceRole().archetype())).toList(),
                initialAttempts.stream().allMatch(attempt -> attempt.policy().replaceable()), initialAttempts);
            DeathRequest intercepted = session.deaths().intercept(pending);
            if (intercepted == null) continue;

            List<LethalAttempt> surviving = new ArrayList<>();
            for (LethalAttempt attempt : intercepted.attempts()) {
                var target = session.player(intercepted.victim());
                boolean roleImmune = target.role().definition().lethalImmunities().stream()
                    .filter(binding -> binding.active(session, target))
                    .anyMatch(binding -> binding.modifier().blocks(new LethalImmunityContext(session, target), attempt));
                if (!attempt.policy().ignoresImmunity() && roleImmune) continue;
                if (!attempt.policy().ignoresImmunity()
                        && attempt.attackKind() == net.methanium.veiled.game.death.AttackKind.DEMON_NIGHT_KILL
                        && session.statuses().hasFlag(target, StatusFlag.NIGHT_KILL_IMMUNE)) continue;
                if (!attempt.policy().ignoresProtection() && protections.stream()
                        .anyMatch(protection -> protection.target().equals(intercepted.victim())
                            && protection.blocks(attempt.attackKind()))) continue;
                surviving.add(attempt);
            }
            if (surviving.isEmpty()) continue;
            requests.add(new DeathRequest(intercepted.victim(), deathCause(surviving, cause),
                surviving.stream().map(attempt -> new DeathSource(attempt.source(), attempt.abilityId(),
                    attempt.attackKind(), attempt.sourceRole().team(), attempt.sourceRole().archetype())).toList(),
                false, surviving));
        }
        if (!requests.isEmpty()) {
            var records = session.deaths().finalizeResolved(requests);
            records.forEach(record -> events.add(new GameEvent.PlayerDied(record)));
        }
        return events;
    }

    private DeathCause deathCause(List<LethalAttempt> attempts, DeathCause batchCause) {
        if (batchCause != DeathCause.NIGHT_KILL) return batchCause;
        return attempts.stream().allMatch(attempt -> attempt.attackKind()
                == net.methanium.veiled.game.death.AttackKind.DEMON_NIGHT_KILL)
            ? DeathCause.NIGHT_KILL : DeathCause.ABILITY;
    }

    private void deliverObservations(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (ObservationRequest request : result.effects().observations()) {
                ObservationRequest effective = result.effects().unreliableInformationForced()
                    ? request.forcedUnreliable() : request;
                session.information().resolve(effective, result.ability().definition().deliveryTiming(),
                    result.ability().definition().id());
            }
        }
    }
}
