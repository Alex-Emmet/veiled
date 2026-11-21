package net.methanium.veiled.game.mechanics.death.life;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.ExecutionProtectionPrevented;
import net.methanium.veiled.game.mechanics.death.model.ExecutionResolution;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionEffect;
import net.methanium.veiled.game.history.life.ExecutionOrigin;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.meeting.BallotRef;
import net.methanium.veiled.game.mechanics.event.GameEvent;

public final class ExecutionService {
    public record ScapegoatSubstitution(UUID original, UUID substitute, ExecutionOrigin origin, long deathBatchId)
            implements net.methanium.veiled.game.history.HistoryFact {}
    private boolean discarded;
    public void discardForGameEnd() { discarded = true; pending.clear(); }
    private final GameSession session;
    private final java.util.Deque<ExecutionRecord> pending = new java.util.ArrayDeque<>();
    public ExecutionService(GameSession session) { this.session = session; }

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

        var registrationMatches = session.committedEffects().prepareExecutionRegistrationMatches(target.id());
        var role = target.role().definition();
        var roleBeforeExecution = new net.methanium.veiled.game.history.role.RoleSnapshot(
            role.id(), target.effectiveTeam(), role.archetype());
        long before = session.ledger().latestFactId();
        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            DeathRequest.execution(effect.victim(), origin, true)));
        ExecutionRecord execution = deaths.isEmpty()
            ? ExecutionRecord.preventedWithOrigin(session.round(), session.currentTick(), effect.victim(),
                roleBeforeExecution, origin)
            : ExecutionRecord.successfulWithOrigin(session.round(), session.currentTick(), effect.victim(),
                roleBeforeExecution, deaths.getFirst().batchId(), origin);
        session.ledger().execution(session.factContext(), execution);
        session.committedEffects().commitExecutionRegistrationMatches(execution, registrationMatches);
        pending.addLast(execution);
        boolean protectedExecution = deaths.isEmpty() && session.ledger().timeline().stream()
            .anyMatch(fact -> fact.id() > before && fact.value() instanceof ExecutionProtectionPrevented protection
                && protection.victim().equals(effect.victim()));
        if (allowSubstitution && protectedExecution) {
            var scapegoat = session.playersBySeat().stream().filter(player -> player.alive() && !player.id().equals(effect.victim())
                && player.role().definition().id().equals("scapegoat")
                && !session.statuses().hasFlag(player, net.methanium.veiled.game.mechanics.status.StatusFlag.DUD_ABILITIES)
                && session.selectedRoles().facts(ScapegoatSubstitution.class).stream().noneMatch(used -> used.substitute().equals(player.id())))
                .findFirst();
            if (scapegoat.isPresent()) {
                var replacement = execute(new ExecutionEffect(effect.source(), scapegoat.get().id(), false, effect.nominationId()), false, origin);
                if (replacement.execution() != null && replacement.execution().died()) {
                    deaths = replacement.deaths();
                    session.ledger().causalFact(session.factContext(), new ScapegoatSubstitution(effect.victim(), scapegoat.get().id(),
                        origin, replacement.execution().deathBatchId()));
                }
            }
        }
        if (session.phase() == net.methanium.veiled.game.session.state.MatchPhase.MEETING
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
