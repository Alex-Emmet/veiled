package net.methanium.veiled.game.ability;

@FunctionalInterface
public interface TargetSpecResolver {
    TargetSpec resolve(TargetSpecContext context);

    static TargetSpecResolver excludingRoleMemory(TargetSpec spec,
            net.methanium.veiled.game.memory.MemoryKey<java.util.UUID> key) {
        return context -> {
            var previous = context.actor().role().memory().get(key);
            var excluded = new java.util.HashSet<>(spec.excludedPlayers());
            previous.ifPresent(excluded::add);
            return spec.withExcludedPlayers(excluded);
        };
    }
}
