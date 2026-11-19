package net.methanium.veiled.game.mechanics.death.rules;

import net.methanium.veiled.game.mechanics.death.model.*;

@FunctionalInterface
public interface DeathInterceptor {
    DeathInterception intercept(DeathInterceptionContext context, DeathRequest request);
    /** Lower order values resolve first, then seat order and declaration order. */
    default int order() { return 0; }
}
