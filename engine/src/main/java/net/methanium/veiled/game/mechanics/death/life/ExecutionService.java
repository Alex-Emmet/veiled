package net.methanium.veiled.game.mechanics.death.life;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.ExecutionProtectionPrevented;
import net.methanium.veiled.game.mechanics.death.model.ExecutionResolution;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionEffect;
import net.methanium.veiled.game.history.life.ExecutionOrigin;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.meeting.BallotRef;
import net.methanium.veiled.game.history.role.RoleSnapshot;
import net.methanium.veiled.game.mechanics.effect.ExecutionRegistrationWinEffect;
import net.methanium.veiled.game.mechanics.event.GameEvent;

public final class ExecutionService {
    private record PreparedSubstitution(UUID candidate, ExecutionSubstitutionRule.Completion completion) {}

    private boolean discarded;
    public void discardForGameEnd() { discarded = true; pending.clear(); }
    private final GameSession session;
    private final java.util.Deque<ExecutionRecord> pending = new java.util.ArrayDeque<>();
    public ExecutionService(GameSession session) { this.session = session; }

    public static final class PreparedExecution {
        private final ExecutionService owner;
        private final UUID victim;
        private final RoleSnapshot role;
        private final ExecutionOrigin origin;
        private final List<ExecutionRegistrationWinEffect> registrationMatches;
        private ExecutionRecord committed;

        private PreparedExecution(ExecutionService owner, UUID victim, RoleSnapshot role, ExecutionOrigin origin,
                List<ExecutionRegistrationWinEffect> registrationMatches) {
            this.owner = owner;
            this.victim = victim;
            this.role = role;
            this.origin = origin;
            this.registrationMatches = registrationMatches;
        }

        public ExecutionOrigin origin() { return origin; }
    }

    public PreparedExecution prepareExecution(UUID victim, ExecutionOrigin origin) {
        if (discarded) throw new IllegalStateException("Execution service has been discarded");
        Objects.requireNonNull(origin, "origin");
        var target = session.player(victim);
        if (!target.alive()) throw new IllegalArgumentException("Execution requires a living victim");
        return new PreparedExecution(this, victim, RoleSnapshot.from(target), origin,
            session.committedEffects().prepareExecutionRegistrationMatches(victim));
    }

    public ExecutionRecord recordPrevented(PreparedExecution prepared) {
        return commitExecution(prepared, -1L);
    }

    public ExecutionRecord recordSuccessful(PreparedExecution prepared, DeathRecord death) {
        if (death.cause() != DeathCause.EXECUTION || !prepared.victim.equals(death.victim()) || death.batchId() < 0)
            throw new IllegalArgumentException("Death does not settle the prepared execution");
        return commitExecution(prepared, death.batchId());
    }

    private ExecutionRecord commitExecution(PreparedExecution prepared, long deathBatchId) {
        if (prepared.owner != this) throw new IllegalArgumentException("Foreign execution preparation");
        if (prepared.committed != null) {
            if (prepared.committed.deathBatchId() != deathBatchId)
                throw new IllegalStateException("Conflicting execution settlement");
            return prepared.committed;
        }

        if (discarded) throw new IllegalStateException("Execution service has been discarded");
        var execution = new ExecutionRecord(session.round(), session.currentTick(), prepared.victim, prepared.role,
            deathBatchId, prepared.origin);
        session.ledger().execution(session.factContext(), execution);
        session.committedEffects().commitExecutionRegistrationMatches(execution, prepared.registrationMatches);
        pending.addLast(execution);
        prepared.committed = execution;
        return execution;
    }

    public ExecutionResolution execute(ExecutionEffect effect) {
        return execute(effect, true, null);
    }

    private ExecutionResolution execute(ExecutionEffect effect, boolean allowSubstitution, ExecutionOrigin inheritedOrigin) {
        if (discarded) return new ExecutionResolution(null, List.of());
        var target = session.player(effect.victim());
        if (!target.alive()) return new ExecutionResolution(null, List.of());
        var origin = inheritedOrigin;
        if (origin == null) {
            BallotRef ballot = null;
            if (effect.nominationId() != null) {
                var nomination = session.ledger().nomination(effect.nominationId())
                    .orElseThrow(() -> new IllegalStateException("Missing execution ballot"));
                if (!nomination.nominee().equals(effect.victim()))
                    throw new IllegalArgumentException("Execution ballot names a different nominee");
                ballot = new BallotRef(nomination.round(), nomination.nominationId());
            }
            origin = new ExecutionOrigin(session.round(), session.currentTick(), ballot);
        }

        var prepared = prepareExecution(target.id(), origin);
        long before = session.ledger().latestFactId();
        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            DeathRequest.execution(effect.victim(), origin, true)));
        ExecutionRecord execution = deaths.isEmpty()
            ? recordPrevented(prepared) : recordSuccessful(prepared, deaths.getFirst());
        boolean protectedExecution = deaths.isEmpty() && session.ledger().factsAfter(ExecutionProtectionPrevented.class, before)
            .stream().anyMatch(fact -> fact.value().victim().equals(effect.victim()));
        if (allowSubstitution && protectedExecution) {
            var substitute = prepareSubstitution(execution);
            if (substitute != null) {
                var replacement = execute(new ExecutionEffect(effect.source(), substitute.candidate(), false, effect.nominationId()), false, origin);
                if (replacement.execution() != null && replacement.execution().died()) {
                    deaths = replacement.deaths();
                    session.ledger().causalFact(session.factContext(), substitute.completion().evidence(replacement.execution()));
                }
            }
        }
        if (session.phase() == net.methanium.veiled.game.session.state.MatchPhase.MEETING
                && effect.countsTowardMeetingLimit()) {
            session.meeting().registerExecutionAttempt();
        }
        return new ExecutionResolution(execution, deaths);
    }

    private PreparedSubstitution prepareSubstitution(ExecutionRecord prevented) {
        var substitutions = session.content().ruleContributions().executionSubstitutions();
        if (substitutions.isEmpty()) return null;

        for (var candidate : session.playersBySeat()) {
            if (!candidate.alive() || candidate.id().equals(prevented.player()) || candidate.role() == null) continue;
            var rule = substitutions.get(candidate.role().definition().id());
            if (rule == null) continue;
            var completion = rule.prepare(session, candidate, prevented);
            if (completion.isPresent()) return new PreparedSubstitution(candidate.id(), completion.orElseThrow());
        }
        return null;
    }

    private boolean ready(ExecutionRecord execution) {
        return session.choices().pending().stream().noneMatch(choice ->
            choice.input().trigger() instanceof GameEvent.PlayerDied death && death.death().batchId() == execution.deathBatchId());
    }

    public boolean hasPending() { return pending.stream().anyMatch(this::ready); }

    public List<GameEvent> drainResolved() {
        List<GameEvent> events = new java.util.ArrayList<>();
        for (ExecutionRecord execution : pending) {
            if (!ready(execution)) continue;
            session.audit("execution_resolved", execution.toString());
            if (execution.died()) events.add(new GameEvent.PlayerExecuted(execution));
        }
        pending.removeIf(this::ready);
        return List.copyOf(events);
    }
}
