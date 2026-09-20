package net.methanium.veiled.game.ability;

@FunctionalInterface
public interface TargetSpecResolver {
    TargetSpec resolve(TargetSpecContext context);
}
