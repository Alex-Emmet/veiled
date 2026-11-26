package net.methanium.veiled.game.mechanics.death.life;

import net.methanium.veiled.game.content.core.roles.policies.CorePotentialManRules;
import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.history.life.ExecutionOrigin;
import net.methanium.veiled.game.history.life.LethalAttemptDeathLink;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.ObjLongConsumer;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.history.role.RoleSnapshot;
import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.game.history.action.ResultContextRecord;
import net.methanium.veiled.game.history.role.SuccessionRecord;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public final class DeathService {
    private final GameSession session;
    private long nextBatchId;
    private long nextDeathSequence;
    private record PendingFangGu(HistoricalIdentity predecessor, HistoricalIdentity before,
            HistoricalIdentity after, long attackFactId, long replacementFactId) {}
    private final Map<UUID, PendingFangGu> pendingFangGu = new LinkedHashMap<>();

    public DeathService(GameSession session) { this.session = session; }

    public List<DeathRecord> resolve(Collection<DeathRequest> requests) {
        return finalizeRequests(requests, true, null);
    }

    public record InterceptionTrace(DeathRequest request, List<Long> terminalOrdinals, List<Long> deferredOrdinals) {
        public InterceptionTrace {
            terminalOrdinals = List.copyOf(terminalOrdinals);
            deferredOrdinals = List.copyOf(deferredOrdinals);
        }
    }

    public DeathRequest interceptOnce(DeathRequest request) {
        return interceptWithTrace(request).request();
    }

    public InterceptionTrace interceptWithTrace(DeathRequest request) {
        var terminal = new ArrayList<Long>();
        var deferred = new ArrayList<Long>();
        var result = applyInterceptors(request, terminal, deferred);
        return new InterceptionTrace(result, terminal, deferred);
    }

    @Deprecated
    public DeathRequest intercept(DeathRequest request) {
        return interceptOnce(request);
    }

    public List<DeathRecord> finalizeResolved(Collection<DeathRequest> requests) {
        return finalizeRequests(requests, false, null);
    }

    public List<DeathRecord> finalizeResolved(Collection<DeathRequest> requests,
            ObjLongConsumer<DeathRequest> committed) {
        return finalizeRequests(requests, false, committed);
    }

    private List<DeathRecord> finalizeRequests(Collection<DeathRequest> requests, boolean intercept,
            ObjLongConsumer<DeathRequest> committed) {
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
                new DeathEventId(session.matchId().value(), nextDeathSequence++), session.resolution().logicalPhase());
            long deathFactId = session.ledger().death(session.factContext(), record).id();
            if (committed != null) committed.accept(request, deathFactId);
            if (request.successionCause() == SuccessionCause.POTENTIAL_MAN_REDIRECTION) {
                CorePotentialManRules.redirectFact(session, request).ifPresent(source ->
                    session.ledger().causalFact(session.factContext(), new ResultContextRecord(ResultContextRecord.Kind.REDIRECTED_SUCCESSION,
                        source.value().originalIdentity(), List.of(HistoricalIdentity.from(victim)), List.of(source.id(), deathFactId), "")));
            }
            PendingFangGu jump = pendingFangGu.remove(victim.id());
            if (jump != null && request.sources().stream().anyMatch(source ->
                    source.actor().equals(victim.id()) && source.abilityId().equals("fang_gu_succession"))) {
                session.ledger().causalFact(session.factContext(), new SuccessionRecord(new SuccessionRecord.Ability("fang_gu_kill"),
                    jump.predecessor(), jump.before(), jump.after(), record, null,
                    List.of(jump.attackFactId(), jump.replacementFactId(), deathFactId)));
            }
            if (session.journal() != null) session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.Death(record)));
            for (var attempt : request.attempts()) {
                if (attempt.factId() == 0) continue;
                var link = new LethalAttemptDeathLink(attempt.factId(), deathFactId, attempt.executionId());
                session.ledger().causalFact(session.factContext(), link);
                if (session.journal() != null)
                    session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.LethalDeathLink(link)));
            }
            session.audit("death", record.toString());
            records.add(record);
        }
        List<DeathRecord> finalized = List.copyOf(records);
        pendingFangGu.clear();
        CorePotentialManRules.finalized(session, finalized, merged);
        victims.forEach(session.actions()::reconcilePlayer);
        session.onDeathsFinalized(finalized);
        return finalized;
    }

    public DeathRecord resolve(UUID victim, DeathCause cause) {
        var request = cause == DeathCause.EXECUTION
            ? DeathRequest.execution(victim, new ExecutionOrigin(session.round(), session.currentTick(), null), false)
            : new DeathRequest(victim, cause, List.of(), false);
        return resolve(List.of(request)).stream()
            .findFirst().orElse(null);
    }

    private DeathRequest applyInterceptors(DeathRequest initial) {
        return applyInterceptors(initial, new ArrayList<>(), new ArrayList<>());
    }

    private DeathRequest applyInterceptors(DeathRequest initial, List<Long> terminal, List<Long> deferredOrdinals) {
        if (!initial.replaceable()) return initial;
        DeathRequest current = session.committedEffects().interceptExecution(initial);
        if (current == null) {
            terminal.addAll(initial.contributionOrdinals());
            return null;
        }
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
                session.ledger().causalFact(session.factContext(), new ExecutionProtectionPrevented(current.victim(), player.id(), binding.id(),
                    HistoricalIdentity.from(player), HistoricalIdentity.from(session.player(current.victim()))));
            if (current.cause() == DeathCause.EXECUTION && result instanceof DeathInterception.Redirected) {
                throw new IllegalStateException("Execution death may be cancelled but not redirected");
            }
            if (result instanceof DeathInterception.Cancelled || result instanceof DeathInterception.Protected) {
                terminal.addAll(current.contributionOrdinals());
            } else if (result instanceof DeathInterception.PreventedFirst && !current.contributionOrdinals().isEmpty()) {
                terminal.add(current.contributionOrdinals().getFirst());
            } else if (result instanceof DeathInterception.Deferred && !current.contributionOrdinals().isEmpty()) {
                deferredOrdinals.add(current.contributionOrdinals().getFirst());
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

    public ExactWork<Void> beginFinalLethal(List<DeathRequest> requests, List<GameEvent> events,
            ObjLongConsumer<DeathRequest> committed, Consumer<List<DeathRecord>> finished) {
        if (requests.isEmpty()) return ExactWork.once(() -> {
            finished.accept(List.of());
            return null;
        });

        Map<UUID, DeathRequest> merged = new HashMap<>();
        List<UUID> victims = new ArrayList<>();
        return ExactWork.forEach(requests, request -> {
            if (!merged.containsKey(request.victim())) victims.add(request.victim());
            merged.merge(request.victim(), request, DeathRequest::merge);
        })
            .then(ignored -> ExactWork.sequence(victims, victim -> {
                var request = merged.get(victim);
                Map<UUID, LethalAttempt.SourceRole> sourceRoles = new HashMap<>();
                return ExactWork.forEach(request.attempts(), attempt -> {
                    if (attempt.sourceRole() != null) sourceRoles.putIfAbsent(attempt.source(), attempt.sourceRole());
                }).map(indexed -> new ReplacementInput(request, sourceRoles));
            }))
            .map(inputs -> {
                // Replacement can transform roles before the entire death batch becomes visible.
                finished.accept(finalizeResolved(replaceFinalLethal(inputs, events), committed));
                return null;
            });
    }

    private record ReplacementInput(DeathRequest request, Map<UUID, LethalAttempt.SourceRole> sourceRoles) {}

    private List<DeathRequest> replaceFinalLethal(List<ReplacementInput> inputs, List<GameEvent> events) {
        pendingFangGu.clear();
        record BoundRule(GamePlayer owner, int roleGeneration, RoleModifierBinding<LethalReplacementRule> binding) {}
        List<DeathRequest> finalRequests = new ArrayList<>();
        for (ReplacementInput input : inputs) {
            DeathRequest current = input.request();
            var rules = session.playersBySeat().stream().filter(player -> player.role() != null)
                .flatMap(player -> {
                    var snapshot = input.sourceRoles().get(player.id());
                    var definition = snapshot == null ? player.role().definition() : session.content().role(snapshot.roleId());
                    return definition.lethalReplacements().stream()
                        .map(binding -> new BoundRule(player, player.roleGeneration(), binding));
                })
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
                var fangGu = binding.id().equals("fang_gu_jump") && !replacement.transformations().isEmpty();
                HistoricalIdentity predecessor = fangGu ? HistoricalIdentity.from(owner) : null;
                HistoricalIdentity before = fangGu ? HistoricalIdentity.from(session.player(current.victim())) : null;
                long attackFactId = 0;
                if (fangGu) {
                    var attack = current.attempts().stream().filter(attempt -> attempt.source().equals(owner.id())
                        && attempt.abilityId().equals("fang_gu_kill") && attempt.sourceRole() != null
                        && attempt.sourceRole().roleId().equals("fang_gu")).findFirst().orElseThrow();
                    attackFactId = session.ledger().recordFact(session.factContext(), attack).id();
                }
                long replacementFactId = 0;
                for (var fact : replacement.causalFacts()) {
                    long id = session.ledger().recordFact(session.factContext(), fact).id();
                    if (fact instanceof net.methanium.veiled.game.history.life.LethalReplacementRecord) replacementFactId = id;
                }
                for (var transform : replacement.transformations()) {
                    events.add(session.roles().transform(transform.target(), session.content().role(transform.newRoleId())));
                }
                if (fangGu) pendingFangGu.put(owner.id(), new PendingFangGu(predecessor, before,
                    HistoricalIdentity.from(session.player(current.victim())), attackFactId, replacementFactId));
                for (var effect : replacement.roleMemory()) {
                    switch (effect) {
                        case RoleMemoryEffect.Set<?> set -> setReplacementMemory(set);
                        case RoleMemoryEffect.Remove remove ->
                            session.player(remove.target()).role().memory().remove(remove.key());
                    }
                }
                replacement.matchMemory().forEach(effect -> effect.apply(session.memory()));
                var executions = current.executionIds();
                replacement.additionalDeaths().stream().map(request -> request.withExecutionIds(executions)).forEach(finalRequests::add);
                current = replacement.request();
                if (current != null) current = current.withExecutionIds(executions);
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
