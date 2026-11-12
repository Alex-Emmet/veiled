package net.methanium.veiled.game.death;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.ExecutionEffect;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.event.GameEvent;

public final class ExecutionService {
    public record ScapegoatSubstitution(UUID original, UUID substitute, Long nominationId, long deathBatchId) {}
    private boolean discarded;
    public void discardForGameEnd() { discarded = true; pending.clear(); }
    private final GameSession session;
    private final java.util.Deque<ExecutionRecord> pending = new java.util.ArrayDeque<>();
    public ExecutionService(GameSession session) { this.session = session; }

    public ExecutionResolution execute(ExecutionEffect effect) {
        return execute(effect, true);
    }

    private ExecutionResolution execute(ExecutionEffect effect, boolean allowSubstitution) {
        if (discarded) return new ExecutionResolution(null, List.of());
        var target = session.player(effect.victim());
        if (!target.alive()) return new ExecutionResolution(null, List.of());
        var registrationMatches = session.committedEffects().prepareExecutionRegistrationMatches(target.id());
        var role = target.role().definition();
        var roleBeforeExecution = new net.methanium.veiled.game.history.RoleSnapshot(
            role.id(), target.effectiveTeam(), role.archetype());
        long before = session.ledger().latestFactId();
        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            new DeathRequest(effect.victim(), DeathCause.EXECUTION, List.of(), true)));
        ExecutionRecord execution = deaths.isEmpty()
            ? ExecutionRecord.prevented(session.round(), session.currentTick(), effect.victim(),
                roleBeforeExecution, effect.nominationId())
            : ExecutionRecord.successful(session.round(), session.currentTick(), effect.victim(),
                roleBeforeExecution, deaths.getFirst().batchId(), effect.nominationId());
        session.ledger().execution(session.factContext(), execution);
        session.committedEffects().commitExecutionRegistrationMatches(execution, registrationMatches);
        pending.addLast(execution);
        boolean protectedExecution = deaths.isEmpty() && session.ledger().timeline().stream()
            .anyMatch(fact -> fact.id() > before && fact.value() instanceof ExecutionProtectionPrevented protection
                && protection.victim().equals(effect.victim()));
        if (allowSubstitution && protectedExecution) {
            var scapegoat = session.playersBySeat().stream().filter(player -> player.alive() && !player.id().equals(effect.victim())
                && player.role().definition().id().equals("scapegoat")
                && !session.statuses().hasFlag(player, net.methanium.veiled.game.status.StatusFlag.DUD_ABILITIES)
                && session.selectedRoles().facts(ScapegoatSubstitution.class).stream().noneMatch(used -> used.substitute().equals(player.id())))
                .findFirst();
            if (scapegoat.isPresent()) {
                var replacement = execute(new ExecutionEffect(effect.source(), scapegoat.get().id(), false, effect.nominationId()), false);
                if (replacement.execution() != null && replacement.execution().died()) {
                    deaths = replacement.deaths();
                    session.ledger().causalFact(session.factContext(), new ScapegoatSubstitution(effect.victim(), scapegoat.get().id(),
                        effect.nominationId(), replacement.execution().deathBatchId()));
                }
            }
        }
        if (session.phase() == net.methanium.veiled.game.MatchPhase.MEETING
                && effect.countsTowardMeetingLimit()) {
            session.meeting().registerExecutionAttempt();
        }
        return new ExecutionResolution(execution, deaths);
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
