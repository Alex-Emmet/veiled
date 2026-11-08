package net.methanium.veiled.game.ability;

@FunctionalInterface
public interface TargetSpecResolver {
    TargetSpec resolve(TargetSpecContext context);

    static TargetSpecResolver excludingThirdConsecutiveSelection(TargetSpec spec) {
        return context -> {
            var session = context.session();
            var previous = session.ledger().selectedAbilityDecision(session.round() - 1,
                context.actor().id(), context.ability().instanceId());
            var beforePrevious = session.ledger().selectedAbilityDecision(session.round() - 2,
                context.actor().id(), context.ability().instanceId());
            if (previous.isEmpty() || beforePrevious.isEmpty()
                    || !(previous.get().target() instanceof AbilityTarget.PlayerTarget target)
                    || !target.equals(beforePrevious.get().target())) return spec;
            var exclusions = new java.util.ArrayList<>(spec.exclusions());
            exclusions.add(new TargetExclusion(target.playerId(), "tooltip.veiled.target.third_consecutive"));
            return spec.withExclusions(exclusions);
        };
    }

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
