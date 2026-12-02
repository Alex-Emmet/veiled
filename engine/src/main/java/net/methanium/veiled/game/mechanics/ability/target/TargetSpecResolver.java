package net.methanium.veiled.game.mechanics.ability.target;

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
            if (previous.isEmpty() || beforePrevious.isEmpty()) return spec;
            var previousTargets = previous.get().target().explicitPlayers();
            var beforePreviousTargets = beforePrevious.get().target().explicitPlayers();
            var exclusions = new java.util.ArrayList<>(spec.exclusions());
            for (var target : previousTargets) {
                if (beforePreviousTargets.contains(target)) {
                    exclusions.add(new TargetExclusion(target, "tooltip.veiled.target.third_consecutive"));
                }
            }
            return spec.withExclusions(exclusions);
        };
    }

    static TargetSpecResolver excludingRoleMemory(TargetSpec spec,
            net.methanium.veiled.game.knowledge.memory.MemoryKey<java.util.UUID> key) {
        return context -> {
            var previous = context.actor().role().memory().get(key);
            var excluded = new java.util.HashSet<>(spec.excludedPlayers());
            previous.ifPresent(excluded::add);
            return spec.withExcludedPlayers(excluded);
        };
    }
}
