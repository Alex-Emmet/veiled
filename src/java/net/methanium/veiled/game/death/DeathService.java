package net.methanium.veiled.game.death;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.history.RoleSnapshot;
import net.methanium.veiled.game.role.RoleModifierBinding;
import net.methanium.veiled.game.action.RoleMemoryEffect;
import net.methanium.veiled.game.event.GameEvent;

public final class DeathService {
    private final GameSession session;
    private long nextBatchId;
    private long nextDeathSequence;

    public DeathService(GameSession session) { this.session = session; }

    public List<DeathRecord> resolve(Collection<DeathRequest> requests) {
        return finalizeRequests(requests, true);
    }

    public DeathRequest interceptOnce(DeathRequest request) {
        return applyInterceptors(request);
    }

    @Deprecated
    public DeathRequest intercept(DeathRequest request) {
        return interceptOnce(request);
    }

    public List<DeathRecord> finalizeResolved(Collection<DeathRequest> requests) {
        return finalizeRequests(requests, false);
    }

    private List<DeathRecord> finalizeRequests(Collection<DeathRequest> requests, boolean intercept) {
        long batchId = nextBatchId++;
        int livingBefore = (int) session.players().stream().filter(GamePlayer::alive).count();
        Map<UUID, DeathRequest> merged = new LinkedHashMap<>();
        for (DeathRequest initial : requests) {
            DeathRequest request = intercept ? applyInterceptors(initial) : initial;
            if (request == null) continue;
            GamePlayer victim = session.player(request.victim());
            if (!victim.alive()) continue;
            merged.merge(victim.id(), request, DeathRequest::merge);
        }

        List<GamePlayer> victims = merged.keySet().stream()
            .map(session::player).filter(GamePlayer::alive).toList();
        Map<UUID, RoleSnapshot> snapshots = new LinkedHashMap<>();
        for (GamePlayer victim : victims) {
            var definition = victim.role().definition();
            snapshots.put(victim.id(), new RoleSnapshot(definition.id(), victim.effectiveTeam(), definition.archetype()));
        }
        for (GamePlayer victim : victims) victim.markDead();
        session.selectedRoles().expireGrants();
        for (GamePlayer victim : victims) session.schedule().retireDeath(victim.id());
        for (GamePlayer victim : victims) session.statuses().expireSourceDeath(victim.id());

        int livingAfter = livingBefore - victims.size();
        List<DeathRecord> records = new ArrayList<>();
        for (GamePlayer victim : victims) {
            DeathRequest request = merged.get(victim.id());
            DeathRecord record = new DeathRecord(victim.id(), request.cause(), session.round(),
                session.phase(), request.sources(), snapshots.get(victim.id()), batchId, livingBefore, livingAfter,
                new DeathEventId(session.matchId().value(), nextDeathSequence++));
            session.ledger().death(session.factContext(), record);
            if (session.journal() != null) session.journal().death(record);
            session.audit("death", record.toString());
            records.add(record);
        }
        List<DeathRecord> finalized = List.copyOf(records);
        net.methanium.veiled.game.core.CorePotentialManRules.finalized(session, finalized, merged);
        session.onDeathsFinalized(finalized);
        return finalized;
    }

    public DeathRecord resolve(UUID victim, DeathCause cause) {
        return resolve(List.of(new DeathRequest(victim, cause, List.of(), false))).stream()
            .findFirst().orElse(null);
    }

    private DeathRequest applyInterceptors(DeathRequest initial) {
        if (!initial.replaceable()) return initial;
        DeathRequest current = session.committedEffects().interceptExecution(initial);
        if (current == null) return null;
        var interceptors = session.playersBySeat().stream().filter(player -> player.role() != null)
            .flatMap(player -> player.role().functionalDefinition().deathInterceptors().stream()
                .map(binding -> new SimpleImmutableEntry<>(player, binding)))
            .sorted(Comparator
                .comparingInt((java.util.AbstractMap.SimpleImmutableEntry<GamePlayer, RoleModifierBinding<DeathInterceptor>> entry) ->
                    entry.getValue().modifier().order())
                .thenComparingInt(entry -> entry.getKey().seatIndex())
                .thenComparing(entry -> entry.getValue().id()))
            .toList();
        for (var entry : interceptors) {
            GamePlayer player = entry.getKey();
            RoleModifierBinding<DeathInterceptor> binding = entry.getValue();
            if (!binding.active(session, player)) continue;
            DeathInterception result = binding.modifier().intercept(
                new DeathInterceptionContext(session, player, player.role()), current);
            if (current.cause() == DeathCause.EXECUTION && result instanceof DeathInterception.Protected)
                session.ledger().causalFact(session.factContext(), new ExecutionProtectionPrevented(current.victim(), player.id(), binding.id()));
            if (current.cause() == DeathCause.EXECUTION && result instanceof DeathInterception.Redirected) {
                throw new IllegalStateException("Execution death may be cancelled but not redirected");
            }
            current = switch (result) {
                case DeathInterception.Unchanged unchanged -> unchanged.request();
                case DeathInterception.Redirected redirected -> redirected.request();
                case DeathInterception.Cancelled ignored -> null;
                case DeathInterception.Protected ignored -> null;
                case DeathInterception.PreventedFirst prevented -> prevented.remainder();
                case DeathInterception.Deferred deferred -> {
                    session.schedule().add(deferred.commitment());
                    yield deferred.remainder();
                }
            };
            if (current == null) return null;
            if (!current.victim().equals(initial.victim())) return current;
        }
        return current;
    }

    public List<DeathRequest> replaceFinalLethal(List<DeathRequest> requests,
            List<GameEvent> events) {
        record BoundRule(GamePlayer owner, int roleGeneration, RoleModifierBinding<LethalReplacementRule> binding) {}
        List<DeathRequest> finalRequests = new ArrayList<>();
        Map<UUID, DeathRequest> merged = new LinkedHashMap<>();
        for (DeathRequest request : requests) merged.merge(request.victim(), request, DeathRequest::merge);
        for (DeathRequest initial : merged.values()) {
            DeathRequest current = initial;
            var rules = session.playersBySeat().stream().filter(player -> player.role() != null)
                .flatMap(player -> initial.attempts().stream().filter(attempt -> attempt.source().equals(player.id()))
                    .map(net.methanium.veiled.game.action.LethalAttempt::sourceRole).filter(java.util.Objects::nonNull)
                    .map(snapshot -> session.content().role(snapshot.roleId())).findFirst()
                    .orElse(player.role().definition()).lethalReplacements().stream()
                    .map(binding -> new BoundRule(player, player.roleGeneration(), binding)))
                .sorted(Comparator
                    .comparingInt((BoundRule entry) -> entry.binding().modifier().order())
                    .thenComparingInt(entry -> entry.owner().seatIndex())
                    .thenComparing(entry -> entry.binding().id()))
                .toList();
            for (var entry : rules) {
                var owner = entry.owner();
                var binding = entry.binding();
                if (owner.roleGeneration() != entry.roleGeneration() || !binding.active(session, owner)) continue;
                LethalReplacement replacement = binding.modifier().resolve(
                    new LethalReplacementContext(session, owner, owner.role()), current);
                replacement.causalFacts().forEach(fact -> session.ledger().causalFact(session.factContext(), fact));
                for (var transform : replacement.transformations()) {
                    events.add(session.roles().transform(transform.target(), session.content().role(transform.newRoleId())));
                }
                for (var effect : replacement.roleMemory()) {
                    switch (effect) {
                        case RoleMemoryEffect.Set<?> set -> setReplacementMemory(set);
                        case RoleMemoryEffect.Remove remove ->
                            session.player(remove.target()).role().memory().remove(remove.key());
                    }
                }
                replacement.matchMemory().forEach(effect -> effect.apply(session.memory()));
                finalRequests.addAll(replacement.additionalDeaths());
                current = replacement.request();
                if (current == null) break;
            }
            if (current != null) finalRequests.add(current);
        }
        return List.copyOf(finalRequests);
    }

    private <T> void setReplacementMemory(RoleMemoryEffect.Set<T> effect) {
        session.player(effect.target()).role().memory().set(effect.key(), effect.value());
    }
}
