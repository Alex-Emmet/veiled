package net.methanium.veiled.game.effect;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.death.DeathRequest;
import net.methanium.veiled.game.history.RegistrationCheckRecord;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.win.WinClaim;

public final class CommittedEffectService {
    private final GameSession session;
    private final List<ScheduledLethalEffect> scheduledLethals = new ArrayList<>();
    private final List<ExecutionWinEffect> executionWins = new ArrayList<>();
    private final List<ExecutionPardonEffect> pardons = new ArrayList<>();

    public CommittedEffectService(GameSession session) { this.session = session; }

    public void schedule(ScheduledLethalEffect effect) { scheduledLethals.add(effect); }
    public void addWinEffect(ExecutionWinEffect effect) { executionWins.add(effect); }
    public void addPardon(ExecutionPardonEffect effect) { pardons.add(effect); }
    public List<ScheduledLethalEffect> scheduledLethals() { return List.copyOf(scheduledLethals); }
    public List<ExecutionWinEffect> executionWins() { return List.copyOf(executionWins); }
    public List<ExecutionPardonEffect> pardons() { return List.copyOf(pardons); }

    public List<ScheduledLethalEffect> takeDueLethals(int round,
            net.methanium.veiled.game.ability.ResolutionStep step) {
        List<ScheduledLethalEffect> due = scheduledLethals.stream()
            .filter(effect -> effect.resolveRound() == round && effect.resolveStep() == step).toList();
        scheduledLethals.removeAll(due);
        return due;
    }

    public DeathRequest interceptExecution(DeathRequest request) {
        if (request.cause() != DeathCause.EXECUTION) return request;
        for (ExecutionPardonEffect pardon : List.copyOf(pardons)) {
            if (!pardon.target().equals(request.victim()) || session.round() > pardon.expiresAfterRound()) continue;
            var query = session.registration().beginQuery(pardon.source().actor());
            var identity = query.resolve(request.victim());
            for (var trace : query.trace()) {
                session.ledger().causalFact(session.factContext(), new RegistrationCheckRecord(
                    pardon.source().actor(), pardon.source().abilityInstanceId(), pardon.source().abilityId(),
                    trace.subject(), trace));
            }
            if (identity.team() == Team.GOOD) return null;
        }
        return request;
    }

    public List<WinClaim> activeWinClaims() {
        List<WinClaim> claims = new ArrayList<>();
        for (ExecutionWinEffect effect : executionWins) {
            if (session.round() > effect.expiresAfterRound()) continue;
            boolean satisfied = session.ledger().executions().stream().anyMatch(execution ->
                execution.died() && execution.player().equals(effect.executionTarget()) && execution.nominationId() != null
                    && execution.nominationId() == effect.nominationId());
            if (satisfied) claims.add(new WinClaim(effect.winningTeam(), effect.priority(), effect.ruleId(),
                effect.descriptionTranslationKey(), effect.source().actor(), effect.source().roleId()));
        }
        return List.copyOf(claims);
    }

    public void expireEndOfDay(int round) {
        executionWins.removeIf(effect -> effect.expiresAfterRound() < round);
        pardons.removeIf(effect -> effect.expiresAfterRound() < round);
    }
}
