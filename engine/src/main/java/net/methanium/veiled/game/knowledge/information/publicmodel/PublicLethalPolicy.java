package net.methanium.veiled.game.knowledge.information.publicmodel;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;

@FunctionalInterface
public interface PublicLethalPolicy {
    Stream<Contribution> contributions(PublicNightInputs inputs, UUID source);

    @FunctionalInterface
    interface Grants {
        Stream<GrantedAttack> attacks(PublicNightInputs inputs, UUID source, RoleDefinition sourceRole);
    }

    record GrantedAttack(RoleDefinition attackingRole, PublicLethalPolicy policy, List<Requirement> prerequisites,
            UUID retiredSource) {
        public GrantedAttack {
            prerequisites = List.copyOf(prerequisites);
        }
    }

    record Contribution(Set<UUID> victims, int roleRound, List<Requirement> requirements, UUID instigatorVictim, String budgetKey) {
        public Contribution(Set<UUID> victims, int roleRound, List<Requirement> requirements, UUID instigatorVictim) {
            this(victims, roleRound, requirements, instigatorVictim, "night_attack");
        }

        public Contribution requiring(List<Requirement> prerequisites) {
            var combined = new java.util.ArrayList<>(requirements);
            combined.addAll(prerequisites);
            return new Contribution(victims, roleRound, combined, instigatorVictim, budgetKey);
        }

        public Contribution {
            victims = Set.copyOf(victims);
            requirements = List.copyOf(requirements);
        }
    }

    record Requirement(List<UUID> witnesses, BiPredicate<RoleDefinition, Integer> role) {
        public Requirement(List<UUID> witnesses, Predicate<RoleDefinition> role) {
            this(witnesses, (definition, start) -> role.test(definition));
        }

        public Requirement {
            witnesses = List.copyOf(witnesses);
        }
    }
}
