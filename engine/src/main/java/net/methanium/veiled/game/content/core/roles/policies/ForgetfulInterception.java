package net.methanium.veiled.game.content.core.roles.policies;

import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterception;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterceptionContext;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterceptor;

public final class ForgetfulInterception {
    private ForgetfulInterception() {}


    public static DeathInterceptor forgetfulInterception() {
        return new DeathInterceptor() {
            @Override public int order() { return 110; }
            @Override public DeathInterception intercept(DeathInterceptionContext context, DeathRequest request) {
                if (!request.replaceable() || !request.victim().equals(context.owner().id())
                        || context.session().ledger().hasScheduledDeathHistory(context.owner().id()))
                    return new DeathInterception.Unchanged(request);
                return new DeathInterception.Deferred(context.session().schedule().postpone(request.onlyFirstAttempt()), request.remainingAttempts());
            }
        };
    }
}
