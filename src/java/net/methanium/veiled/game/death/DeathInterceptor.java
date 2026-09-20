package net.methanium.veiled.game.death;

@FunctionalInterface
public interface DeathInterceptor {
    DeathInterception intercept(DeathInterceptionContext context, DeathRequest request);
}
