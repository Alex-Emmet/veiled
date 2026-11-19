package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.action.effect.life.ReviveEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.AbilityMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.MatchMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffectPolicy;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryRemoveEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemorySetEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;

import java.util.List;
import java.util.ArrayList;
import java.util.Set;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.event.GameEvent;

final class RoleStateEffectApplier {
    private final GameSession session;

    RoleStateEffectApplier(GameSession session) {
        this.session = session;
    }

    void applyMatchMemory(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            if (!result.successful()) continue;
            for (MatchMemoryEffect<?> effect : result.effects().matchMemoryEffects()) {
                effect.apply(session.memory());
                result.effects().applied();
            }
        }
    }

    void applyRoleMemory(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            boolean unreliableInformation = result.effects().unreliableInformationForced();
            for (RoleMemoryEffect effect : result.effects().roleMemoryEffects()) {
                result.effects().applied();
                switch (effect) {
                    case RoleMemoryEffect.Set<?> set -> applyRoleMemorySet(set);
                    case RoleMemoryEffect.Remove remove -> session.player(remove.target()).role().memory().remove(remove.key());
                }
            }
            for (RoleMemorySetEffect effect : result.effects().roleMemorySets()) {
                if (!unreliableInformation || effect.policy() == RoleMemoryEffectPolicy.ALWAYS) {
                    setMemory(session.player(effect.target()).role().memory(), effect);
                    result.effects().applied();
                }
            }
            for (RoleMemoryRemoveEffect effect : result.effects().roleMemoryRemovals()) {
                if (!unreliableInformation || effect.policy() == RoleMemoryEffectPolicy.ALWAYS) {
                    session.player(effect.target()).role().memory().remove(effect.key());
                    result.effects().applied();
                }
            }
            for (AbilityMemoryEffect effect : result.effects().abilityMemoryEffects()) {
                result.effects().applied();
                var ability = session.findAbility(session.player(effect.owner()), effect.abilityInstanceId());
                switch (effect) {
                    case AbilityMemoryEffect.Set<?> set -> setAbilityMemory(ability.memory(), set);
                    case AbilityMemoryEffect.Remove remove -> ability.memory().remove(remove.key());
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void setAbilityMemory(net.methanium.veiled.game.knowledge.memory.RuntimeMemory memory,
            AbilityMemoryEffect.Set<?> effect) {
        var typed = (AbilityMemoryEffect.Set<T>) effect;
        memory.set(typed.key(), typed.value());
    }

    private <T> void applyRoleMemorySet(RoleMemoryEffect.Set<T> effect) {
        session.player(effect.target()).role().memory().set(effect.key(), effect.value());
    }

    @SuppressWarnings("unchecked")
    private static <T> void setMemory(net.methanium.veiled.game.knowledge.memory.RuntimeMemory memory, RoleMemorySetEffect effect) {
        var key = (net.methanium.veiled.game.knowledge.memory.MemoryKey<T>) effect.key();
        memory.set(key, key.type().cast(effect.value()));
    }

    void applyTransforms(List<AbilityResolution> results, List<GameEvent> events) {
        for (AbilityResolution result : results) {
            for (RoleTransformEffect transform : result.effects().transformations()) {
                result.effects().applied();
                var before = net.methanium.veiled.game.history.role.HistoricalIdentity.from(session.player(transform.target()));
                String previous = session.player(transform.target()).role().definition().id();
                events.add(session.roles().transform(transform.target(), session.content().role(transform.newRoleId())));
                long changeId = session.ledger().recordFact(session.factContext(), new net.methanium.veiled.game.history.role.RoleChangeCauseRecord(
                    session.round(), session.currentTick(), transform.target(), transform.source(), result.ability().instanceId(),
                    result.ability().definition().id(), previous, transform.newRoleId())).id();
                if (transform.predecessor() != null) {
                    var evidence = new java.util.ArrayList<Long>();
                    for (var fact : session.ledger().timeline()) {
                        if ((transform.triggeringDeath() != null && transform.triggeringDeath().equals(fact.value()))
                                || (transform.triggeringExecution() != null && transform.triggeringExecution().equals(fact.value())))
                            evidence.add(fact.id());
                    }
                    evidence.add(changeId);
                    session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.role.SuccessionRecord(
                        result.ability().definition().id(), transform.predecessor(), before,
                        net.methanium.veiled.game.history.role.HistoricalIdentity.from(session.player(transform.target())),
                        transform.triggeringDeath(), transform.triggeringExecution(), evidence));
                }
            }
            for (var pair : result.effects().pairedTransforms()) {
                int firstGeneration = session.player(pair.first()).roleGeneration();
                int secondGeneration = session.player(pair.second()).roleGeneration();
                session.selectedRoles().transform(pair, events);
                if (firstGeneration != session.player(pair.first()).roleGeneration()
                        || secondGeneration != session.player(pair.second()).roleGeneration()) result.effects().applied();
            }
        }
    }

    void applyRevivals(List<AbilityResolution> results, List<GameEvent> events) {
        for (AbilityResolution result : results) {
            for (ReviveEffect revive : result.effects().revivals()) {
                session.life().revive(revive.target()).ifPresent(event -> {
                    result.effects().applied();
                    events.add(event);
                    session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.life.RevivalRecord(
                        session.round(), session.currentTick(), revive.source(), result.ability().instanceId(),
                        result.ability().definition().id(), revive.target()));
                    session.presentation().notice(revive.target(), new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.LIFE_EVENT, "splash.veiled.ability_feedback.title", "feedback.veiled.revived", "", "life"));
                });
            }
        }
    }

    void applyTeamChanges(List<AbilityResolution> results) {
        for (var result : results) {
            // Last committed change in stable resolution order wins.
            for (var change : result.effects().teamChanges()) {
                var previous = session.player(change.target()).effectiveTeam();
                session.selectedRoles().changeTeam(change);
                if (previous != session.player(change.target()).effectiveTeam()) result.effects().applied();
            }
        }
    }
}
