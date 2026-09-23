package net.methanium.veiled.game.action;

import java.util.List;
import java.util.ArrayList;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.death.DeathRequest;
import net.methanium.veiled.game.death.DeathSource;
import net.methanium.veiled.game.death.LethalImmunityContext;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleModifierBinding;
import net.methanium.veiled.game.status.StatusFlag;

public final class EffectResolver {
    private final GameSession session;

    public EffectResolver(GameSession session) {
        this.session = session;
    }

    public EffectApplicationResult apply(List<AbilityResolution> results, DeathCause lethalCause) {
        List<GameEvent> events = new ArrayList<>();
        removeStatuses(results);
        applyStatuses(results);
        applyTransforms(results, events);
        applyRevivals(results, events);
        applyRoleMemory(results);
        applyKnowledge(results);
        applyExecutions(results, events);
        events.addAll(resolveLethalBatch(results, lethalCause));
        deliverObservations(results);
        return new EffectApplicationResult(events);
    }

    private void removeStatuses(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (StatusRemoval removal : result.effects().statusRemovals()) {
                session.statuses().remove(session.player(removal.target()), removal.status());
            }
        }
    }

    private void applyStatuses(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (StatusApplication status : result.effects().statusApplications()) {
                session.statuses().apply(status);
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
                events.add(session.roles().transform(transform.target(), RoleRegistry.get(transform.newRoleId())));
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

    private List<GameEvent> resolveLethalBatch(List<AbilityResolution> results, DeathCause cause) {
        List<LethalAttempt> surviving = new ArrayList<>();
        List<GameEvent> events = new ArrayList<>();
        List<ProtectionEffect> protections = results.stream()
            .flatMap(result -> result.effects().protections().stream()).toList();
        for (AbilityResolution result : results) {
            for (LethalAttempt attempt : result.effects().lethalAttempts()) {
                session.audit("lethal_attempt", attempt.source() + ":" + attempt.target() + ":" + attempt.attackKind());
                if (attempt.attackKind() == net.methanium.veiled.game.death.AttackKind.DEMON_NIGHT_KILL
                        && session.player(attempt.source()).role().definition().team()
                            != net.methanium.veiled.game.role.Team.BAD) {
                    throw new IllegalStateException("Instigator night kill used by non-Bad role " + attempt.source());
                }
                var target = session.player(attempt.target());
                boolean roleImmune = target.role().definition().lethalImmunities().stream()
                    .filter(binding -> binding.active(session, target))
                    .anyMatch(binding -> binding.modifier().blocks(new LethalImmunityContext(session, target), attempt));
                if (!attempt.policy().ignoresImmunity() && roleImmune) continue;
                if (!attempt.policy().ignoresImmunity()
                        && attempt.attackKind() == net.methanium.veiled.game.death.AttackKind.DEMON_NIGHT_KILL
                        && session.statuses().hasFlag(session.player(attempt.target()), StatusFlag.NIGHT_KILL_IMMUNE)) continue;
                if (!attempt.policy().ignoresProtection() && protections.stream()
                        .anyMatch(protection -> protection.target().equals(attempt.target())
                            && protection.blocks(attempt.attackKind()))) continue;
                surviving.add(attempt);
            }
        }
        List<DeathRequest> requests = surviving.stream().collect(
            java.util.stream.Collectors.groupingBy(LethalAttempt::target)).entrySet().stream()
            .map(entry -> new DeathRequest(entry.getKey(), deathCause(entry.getValue(), cause), entry.getValue().stream()
                .map(attempt -> {
                    var actor = session.player(attempt.source());
                    return new DeathSource(attempt.source(), attempt.abilityId(), attempt.attackKind(),
                        actor.role().definition().team(), actor.role().definition().archetype());
                }).toList(), entry.getValue().stream().allMatch(value -> value.policy().replaceable())))
            .toList();
        if (!requests.isEmpty()) {
            var records = session.deaths().resolve(requests);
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
                session.information().resolve(effective, result.ability().definition().deliveryTiming());
            }
        }
    }
}
