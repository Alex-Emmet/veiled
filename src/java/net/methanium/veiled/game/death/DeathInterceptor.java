package net.methanium.veiled.game.death;

@FunctionalInterface
public interface DeathInterceptor {
    DeathInterception intercept(DeathInterceptionContext context, DeathRequest request);
    /** Lower priorities resolve first, then seat order and declaration order. */
    default int priority() { return 0; }
}
