package net.methanium.veiled.game.content.core.roles.policies;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;

import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.rules.DeathInterception;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterceptor;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;
import net.methanium.veiled.game.mechanics.meeting.VoteModifier;

public final class ForgetfulInterception {
    private ForgetfulInterception() {}


    public static DeathInterceptor forgetfulInterception() {
        return new DeathInterceptor() {
            @Override public int order() { return 110; }
            @Override public DeathInterception intercept(net.methanium.veiled.game.mechanics.death.rules.DeathInterceptionContext context,
                    net.methanium.veiled.game.mechanics.death.model.DeathRequest request) {
                boolean used = context.session().ledger().timeline().stream().map(fact -> fact.value())
                    .anyMatch(fact -> fact instanceof net.methanium.veiled.game.mechanics.schedule.ScheduledDeath death
                        && death.request().victim().equals(context.owner().id()));
                if (!request.replaceable() || !request.victim().equals(context.owner().id()) || used)
                    return new DeathInterception.Unchanged(request);
                return new DeathInterception.Deferred(context.session().schedule().postpone(request.onlyFirstAttempt()), request.remainingAttempts());
            }
        };
    }
}
