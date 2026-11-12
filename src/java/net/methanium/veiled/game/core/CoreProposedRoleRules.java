package net.methanium.veiled.game.core;

import java.util.UUID;

import net.methanium.veiled.game.death.DeathInterception;
import net.methanium.veiled.game.death.DeathInterceptor;
import net.methanium.veiled.game.meeting.FirstYesVoteRule;
import net.methanium.veiled.game.meeting.VoteModifier;

public final class CoreProposedRoleRules {
    private CoreProposedRoleRules() {}

    public record FoolSaved(UUID player, net.methanium.veiled.game.history.HistoricalIdentity identity,
            java.util.Set<net.methanium.veiled.game.history.ActionExecutionId> preventedExecutions) {
        public FoolSaved { preventedExecutions = java.util.Set.copyOf(preventedExecutions); }
    }
    public record TwinPair(UUID good, UUID evil) {}

    public static boolean twinsVeto(net.methanium.veiled.game.win.WinClaim claim, net.methanium.veiled.game.GameSession session) {
        if (claim.winningTeam() != net.methanium.veiled.game.role.Team.GOOD) return false;
        return session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(TwinPair.class::isInstance).map(TwinPair.class::cast).anyMatch(pair -> {
                var good = session.player(pair.good());
                var evil = session.player(pair.evil());
                return good.alive() && evil.alive() && good.role().definition().id().equals("good_twin")
                    && evil.role().definition().id().equals("evil_twin");
            });
    }

    public static VoteModifier doubterVote() {
        return lock -> new FirstYesVoteRule(lock.voter().id(), lock.voter().id(),
            "doubter:" + lock.voter().id(), "doubter_vote", lock.session().round(), 10);
    }

    public static DeathInterceptor foolInterception() {
        return new DeathInterceptor() {
            @Override public int order() { return 100; }
            @Override public DeathInterception intercept(net.methanium.veiled.game.death.DeathInterceptionContext context,
                    net.methanium.veiled.game.death.DeathRequest request) {
                boolean used = context.session().ledger().timeline().stream().map(fact -> fact.value())
                    .anyMatch(fact -> fact instanceof FoolSaved saved && saved.player().equals(context.owner().id()));
                if (!request.replaceable() || !request.victim().equals(context.owner().id()) || used)
                    return new DeathInterception.Unchanged(request);
                context.session().ledger().causalFact(context.session().factContext(), new FoolSaved(context.owner().id(),
                    net.methanium.veiled.game.history.HistoricalIdentity.from(context.owner()), request.onlyFirstAttempt().executionIds()));
                return request.remainingAttempts() == null ? new DeathInterception.Protected()
                    : new DeathInterception.PreventedFirst(request.remainingAttempts());
            }
        };
    }

    public static DeathInterceptor forgetfulInterception() {
        return new DeathInterceptor() {
            @Override public int order() { return 110; }
            @Override public DeathInterception intercept(net.methanium.veiled.game.death.DeathInterceptionContext context,
                    net.methanium.veiled.game.death.DeathRequest request) {
                boolean used = context.session().ledger().timeline().stream().map(fact -> fact.value())
                    .anyMatch(fact -> fact instanceof net.methanium.veiled.game.schedule.ScheduledDeath death
                        && death.request().victim().equals(context.owner().id()));
                if (!request.replaceable() || !request.victim().equals(context.owner().id()) || used)
                    return new DeathInterception.Unchanged(request);
                return new DeathInterception.Deferred(context.session().schedule().postpone(request.onlyFirstAttempt()), request.remainingAttempts());
            }
        };
    }
}
