package net.methanium.veiled.game.death;

@FunctionalInterface
public interface DeathInterceptor {
    DeathInterception intercept(DeathInterceptionContext context, DeathRequest request);
    /** Lower order values resolve first, then seat order and declaration order. */
    default int order() { return 0; }
}
