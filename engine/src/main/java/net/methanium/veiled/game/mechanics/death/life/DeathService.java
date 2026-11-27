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
        return beginFinalizeRequests(requests, intercept, committed).finishBlocking();
    }

    public ExactWork<List<DeathRecord>> beginFinalizeResolved(Collection<DeathRequest> requests,
            ObjLongConsumer<DeathRequest> committed) {
        return beginFinalizeRequests(requests, false, committed);
    }

    private ExactWork<List<DeathRecord>> beginFinalizeRequests(Collection<DeathRequest> requests, boolean intercept,
            ObjLongConsumer<DeathRequest> committed) {
        long batchId = nextBatchId++;
        int[] livingBefore = {0};
        Map<UUID, DeathRequest> merged = new LinkedHashMap<>();
        List<GamePlayer> victims = new ArrayList<>();
        Map<UUID, RoleSnapshot> snapshots = new LinkedHashMap<>();
        List<DeathRecord> records = new ArrayList<>();
        return ExactWork.forEach(session.players(), player -> {
            if (player.alive()) livingBefore[0]++;
        }).then(ignored -> ExactWork.forEach(requests, initial -> {
            DeathRequest request = intercept ? applyInterceptors(initial) : initial;
            if (request == null) return;
            GamePlayer victim = session.player(request.victim());
            if (victim.alive()) merged.merge(victim.id(), request, DeathRequest::merge);
        })).then(ignored -> ExactWork.forEach(merged.keySet(), id -> {
            GamePlayer victim = session.player(id);
            if (!victim.alive()) return;
            victims.add(victim);
            snapshots.put(id, RoleSnapshot.from(victim));
        })).then(ignored -> ExactWork.forEach(victims, victim -> {
            DeathRequest request = merged.get(victim.id());
            records.add(new DeathRecord(victim.id(), request.cause(), session.round(), session.phase(),
                request.sources(), snapshots.get(victim.id()), batchId, livingBefore[0], livingBefore[0] - victims.size(),
                new DeathEventId(session.matchId().value(), nextDeathSequence++), session.resolution().logicalPhase()));
        })).then(ignored -> ExactWork.once(() -> {
            for (GamePlayer victim : victims) victim.markDead();
            return null;
        })).then(ignored -> ExactWork.once(() -> {
            session.selectedRoles().expireGrants();
            return null;
        })).then(ignored -> ExactWork.forEach(victims, victim -> session.schedule().retireDeath(victim.id())))
            .then(ignored -> ExactWork.forEach(victims, victim -> session.statuses().expireSourceDeath(victim.id())))
            .then(expired -> ExactWork.sequence(records, record -> {
                GamePlayer victim = session.player(record.victim());
                DeathRequest request = merged.get(victim.id());
                return ExactWork.once(() -> {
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
                    return deathFactId;
                }).then(deathFactId -> ExactWork.forEach(request.attempts(), attempt -> {
                    if (attempt.factId() == 0) return;
                    var link = new LethalAttemptDeathLink(attempt.factId(), deathFactId, attempt.executionId());
                    session.ledger().causalFact(session.factContext(), link);
                    if (session.journal() != null)
                        session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.LethalDeathLink(link)));
                })).map(ignored -> {
                    session.audit("death", record.toString());
                    return null;
                });
            })).then(ignored -> ExactWork.once(() -> {
                pendingFangGu.clear();
                CorePotentialManRules.finalized(session, records, merged);
                return null;
            })).then(ignored -> ExactWork.forEach(victims, session.actions()::reconcilePlayer))
            .map(ignored -> {
                List<DeathRecord> finalized = List.copyOf(records);
                session.onDeathsFinalized(finalized);
                return finalized;
            });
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
            .then(inputs -> beginReplaceFinalLethal(inputs, events))
            .then(replaced -> beginFinalizeResolved(replaced, committed))
            .map(finalized -> {
                finished.accept(finalized);
                return null;
            });
    }

    private record ReplacementInput(DeathRequest request, Map<UUID, LethalAttempt.SourceRole> sourceRoles) {}

    private ExactWork<List<DeathRequest>> beginReplaceFinalLethal(List<ReplacementInput> inputs, List<GameEvent> events) {
        pendingFangGu.clear();
        record BoundRule(GamePlayer owner, int roleGeneration, RoleModifierBinding<LethalReplacementRule> binding) {}
        List<DeathRequest> finalRequests = new ArrayList<>();
        return ExactWork.sequence(inputs, input -> {
            DeathRequest[] current = {input.request()};
            var rules = new java.util.TreeSet<BoundRule>(Comparator
                .comparingInt((BoundRule entry) -> entry.binding().modifier().order())
                .thenComparingInt(entry -> entry.owner().seatIndex())
                .thenComparing(entry -> entry.binding().id()));
            return ExactWork.sequence(session.playersBySeat(), player -> {
                if (player.role() == null) return ExactWork.completed(null);
                var snapshot = input.sourceRoles().get(player.id());
                var definition = snapshot == null ? player.role().definition() : session.content().role(snapshot.roleId());
                int generation = player.roleGeneration();
                return ExactWork.forEach(definition.lethalReplacements(), binding ->
                    rules.add(new BoundRule(player, generation, binding)));
            }).then(captured -> ExactWork.sequence(new ArrayList<>(rules), entry -> {
                if (current[0] == null) return ExactWork.completed(null);
                var owner = entry.owner();
                var binding = entry.binding();
                if (owner.roleGeneration() != entry.roleGeneration() || !binding.active(session, owner)) return ExactWork.completed(null);
                LethalReplacement replacement = binding.modifier().resolve(
                    new LethalReplacementContext(session, owner, owner.role()), current[0]);
                var fangGu = binding.id().equals("fang_gu_jump") && !replacement.transformations().isEmpty();
                HistoricalIdentity predecessor = fangGu ? HistoricalIdentity.from(owner) : null;
                HistoricalIdentity before = fangGu ? HistoricalIdentity.from(session.player(current[0].victim())) : null;
                long attackFactId = 0;
                if (fangGu) {
                    var attack = current[0].attempts().stream().filter(attempt -> attempt.source().equals(owner.id())
                        && attempt.abilityId().equals("fang_gu_kill") && attempt.sourceRole() != null
                        && attempt.sourceRole().roleId().equals("fang_gu")).findFirst().orElseThrow();
                    attackFactId = session.ledger().recordFact(session.factContext(), attack).id();
                }
                long[] replacementFactId = {0};
                long retainedAttackFactId = attackFactId;
                var executions = current[0].executionIds();
                return ExactWork.forEach(replacement.causalFacts(), fact -> {
                    long id = session.ledger().recordFact(session.factContext(), fact).id();
                    if (fact instanceof net.methanium.veiled.game.history.life.LethalReplacementRecord) replacementFactId[0] = id;
                }).then(ignored -> ExactWork.forEach(replacement.transformations(), transform -> {
                    events.add(session.roles().transform(transform.target(), session.content().role(transform.newRoleId())));
                })).then(ignored -> ExactWork.once(() -> {
                    if (fangGu) pendingFangGu.put(owner.id(), new PendingFangGu(predecessor, before,
                        HistoricalIdentity.from(session.player(current[0].victim())), retainedAttackFactId, replacementFactId[0]));
                    return null;
                })).then(ignored -> ExactWork.forEach(replacement.roleMemory(), effect -> {
                    switch (effect) {
                        case RoleMemoryEffect.Set<?> set -> setReplacementMemory(set);
                        case RoleMemoryEffect.Remove remove ->
                            session.player(remove.target()).role().memory().remove(remove.key());
                    }
                })).then(ignored -> ExactWork.forEach(replacement.matchMemory(), effect -> effect.apply(session.memory())))
                    .then(ignored -> ExactWork.forEach(replacement.additionalDeaths(),
                        request -> finalRequests.add(request.withExecutionIds(executions))))
                    .map(ignored -> {
                        current[0] = replacement.request();
                        if (current[0] != null) current[0] = current[0].withExecutionIds(executions);
                        return null;
                    });
            })).map(ignored -> {
                if (current[0] != null) finalRequests.add(current[0]);
                return null;
            });
        }).map(ignored -> List.copyOf(finalRequests));
    }

    private <T> void setReplacementMemory(RoleMemoryEffect.Set<T> effect) {
        session.player(effect.target()).role().memory().set(effect.key(), effect.value());
    }
}
