package net.methanium.veiled.game.mechanics.effect;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.history.information.RegistrationCheckRecord;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.win.model.WinClaim;

public final class CommittedEffectService {
    private final GameSession session;
    private final List<ScheduledLethalEffect> scheduledLethals = new ArrayList<>();
    private final List<ExecutionWinEffect> executionWins = new ArrayList<>();
    private final List<ExecutionRegistrationWinEffect> executionRegistrationWins = new ArrayList<>();
    private final List<ExecutionPardonEffect> pardons = new ArrayList<>();

    public CommittedEffectService(GameSession session) { this.session = session; }

    public void schedule(ScheduledLethalEffect effect) { scheduledLethals.add(effect); }
    public void addWinEffect(ExecutionWinEffect effect) { executionWins.add(effect); }
    public void addExecutionRegistrationWin(ExecutionRegistrationWinEffect effect) { executionRegistrationWins.add(effect); }
    public void addPardon(ExecutionPardonEffect effect) { pardons.add(effect); }
    public List<ScheduledLethalEffect> scheduledLethals() { return List.copyOf(scheduledLethals); }
    public List<ExecutionWinEffect> executionWins() { return List.copyOf(executionWins); }
    public List<ExecutionRegistrationWinEffect> executionRegistrationWins() { return List.copyOf(executionRegistrationWins); }
    public List<ExecutionPardonEffect> pardons() { return List.copyOf(pardons); }

    public List<ScheduledLethalEffect> takeDueLethals(int round,
            net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep step) {
        List<ScheduledLethalEffect> due = scheduledLethals.stream()
            .filter(effect -> session.schedule().isDue(
                net.methanium.veiled.game.mechanics.schedule.PhaseOccurrence.nightStep(effect.resolveRound(), effect.resolveStep()),
                net.methanium.veiled.game.mechanics.schedule.PhaseOccurrence.nightStep(round, step))).toList();
        scheduledLethals.removeAll(due);
        return due;
    }

    public DeathRequest interceptExecution(DeathRequest request) {
        if (request.cause() != DeathCause.EXECUTION) return request;
        for (ExecutionPardonEffect pardon : List.copyOf(pardons)) {
            if (!pardon.target().equals(request.victim()) || session.round() > pardon.expiresAfterRound()) continue;
            var query = session.registration().beginQuery(pardon.source().actor(),
                net.methanium.veiled.game.knowledge.information.registration.RegistrationPurpose.ABILITY_RULE);
            var identity = query.resolve(request.victim());
            for (var trace : query.trace()) {
                session.ledger().causalFact(session.factContext(), new RegistrationCheckRecord(
                    pardon.source().actor(), pardon.source().abilityInstanceId(), pardon.source().abilityId(),
                    trace.subject(), trace));
            }
            if (identity.team() == Team.GOOD) {
                session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.mechanics.death.model.ExecutionProtectionPrevented(
                    request.victim(), pardon.source().actor(), pardon.source().abilityId(),
                    new net.methanium.veiled.game.history.role.HistoricalIdentity(pardon.source().actor(), pardon.source().roleGeneration(),
                        pardon.source().roleId(), pardon.source().roleId(), pardon.source().roleId(), pardon.source().team()),
                    net.methanium.veiled.game.history.role.HistoricalIdentity.from(session.player(request.victim()))));
                return null;
            }
        }
        return request;
    }

    public List<ExecutionRegistrationWinEffect> prepareExecutionRegistrationMatches(UUID victim) {
        List<ExecutionRegistrationWinEffect> matches = new ArrayList<>();
        for (ExecutionRegistrationWinEffect effect : executionRegistrationWins) {
            if (effect.expiry() == CommittedEffectExpiry.END_OF_ROUND
                    && session.round() > effect.expiresAfterRound()) continue;
            if (effect.expiry() == CommittedEffectExpiry.OWNER_DEATH
                    && (!session.player(effect.source().actor()).alive()
                        || session.ledger().diedAfter(effect.source().actor(), effect.ownerLifeSinceTick()))) continue;
            var query = session.registration().beginQuery(effect.source().actor(),
                net.methanium.veiled.game.knowledge.information.registration.RegistrationPurpose.WIN_EVALUATION);
            var registered = query.resolve(victim);
            for (var trace : query.trace()) session.ledger().causalFact(session.factContext(),
                new RegistrationCheckRecord(effect.source().actor(), effect.source().abilityInstanceId(),
                    effect.source().abilityId(), trace.subject(), trace));
            if (registered.roleId().equals(effect.registeredRoleId())) matches.add(effect);
        }
        return List.copyOf(matches);
    }

    public void commitExecutionRegistrationMatches(net.methanium.veiled.game.history.life.ExecutionRecord execution,
            List<ExecutionRegistrationWinEffect> matches) {
        if (!execution.died()) return;
        for (ExecutionRegistrationWinEffect effect : matches) {
            if (effect.source().actor().equals(execution.player())) continue;
            Long ownerDeathTick = effect.expiry() == CommittedEffectExpiry.OWNER_DEATH
                ? effect.ownerLifeSinceTick() : null;
            addWinEffect(new ExecutionWinEffect(effect.source(), execution.player(), execution.nominationId(),
                effect.expiresAfterRound(), effect.winningTeam(), effect.priority(), effect.ruleId(),
                effect.descriptionTranslationKey(), ownerDeathTick));
        }
    }

    public List<WinClaim> activeWinClaims() {
        List<WinClaim> claims = new ArrayList<>();
        for (ExecutionWinEffect effect : executionWins) {
            if (session.round() > effect.expiresAfterRound()) continue;
            if (effect.ownerDeathExpiryAfterTick() != null
                    && session.ledger().diedAfter(effect.source().actor(), effect.ownerDeathExpiryAfterTick())) continue;
            boolean satisfied = session.ledger().executions().stream().anyMatch(execution ->
                execution.died() && execution.player().equals(effect.executionTarget())
                    && (effect.nominationId() == null || java.util.Objects.equals(execution.nominationId(), effect.nominationId())));
            if (satisfied) claims.add(new WinClaim(effect.winningTeam(), effect.priority(), effect.ruleId(),
                effect.descriptionTranslationKey(), effect.source().actor(), effect.source().roleId(),
                new net.methanium.veiled.game.history.role.HistoricalIdentity(effect.source().actor(), effect.source().roleGeneration(),
                    effect.source().roleId(), effect.source().roleId(), effect.source().roleId(), effect.source().team())));
        }
        return List.copyOf(claims);
    }

    public void expireEndOfDay(int round) {
        executionWins.removeIf(effect -> effect.expiresAfterRound() < round);
        executionRegistrationWins.removeIf(effect -> effect.expiry() == CommittedEffectExpiry.END_OF_ROUND
            && effect.expiresAfterRound() < round);
        pardons.removeIf(effect -> effect.expiresAfterRound() < round);
    }
}
