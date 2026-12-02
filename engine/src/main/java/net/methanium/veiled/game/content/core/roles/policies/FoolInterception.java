package net.methanium.veiled.game.content.core.roles.policies;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;

import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.rules.DeathInterception;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterceptor;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;
import net.methanium.veiled.game.mechanics.meeting.VoteModifier;

public final class FoolInterception {
    private FoolInterception() {}

    public record FoolSaved(UUID player, net.methanium.veiled.game.history.role.HistoricalIdentity identity,
            java.util.Set<net.methanium.veiled.game.history.action.ActionExecutionId> preventedExecutions) implements net.methanium.veiled.game.history.HistoryFact {
        public FoolSaved { preventedExecutions = java.util.Set.copyOf(preventedExecutions); }
    }

    public static DeathInterceptor foolInterception() {
        return new DeathInterceptor() {
            @Override public int order() { return 100; }
            @Override public DeathInterception intercept(net.methanium.veiled.game.mechanics.death.rules.DeathInterceptionContext context,
                    net.methanium.veiled.game.mechanics.death.model.DeathRequest request) {
                boolean used = context.session().ledger().timeline().stream().map(fact -> fact.value())
                    .anyMatch(fact -> fact instanceof FoolSaved saved && saved.player().equals(context.owner().id()));
                if (!request.replaceable() || !request.victim().equals(context.owner().id()) || used)
                    return new DeathInterception.Unchanged(request);
                context.session().ledger().causalFact(context.session().factContext(), new FoolSaved(context.owner().id(),
                    net.methanium.veiled.game.history.role.HistoricalIdentity.from(context.owner()), request.onlyFirstAttempt().executionIds()));
                return request.remainingAttempts() == null ? new DeathInterception.Protected()
                    : new DeathInterception.PreventedFirst(request.remainingAttempts());
            }
        };
    }
}
