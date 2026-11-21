package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public record LookoutInputs(List<RoleIdentity> roles,
        Set<String> possibleTargetRoles) implements DomainInputs {
    public record RoleIdentity(String id, Team team) {
        public RoleIdentity {
            Objects.requireNonNull(id);
            Objects.requireNonNull(team);
        }
    }

    public LookoutInputs {
        roles = List.copyOf(roles);
        possibleTargetRoles = Set.copyOf(possibleTargetRoles);
    }

    @Override
    public ExactWork<List<InformationValue>> beginEnumeration() {
        return new LookoutTriples<>(roles, possibleTargetRoles, triple -> {
            String a = triple.get(0), b = triple.get(1), c = triple.get(2);
            return List.of(
                InformationValue.roles(List.of(a, b, c)), InformationValue.roles(List.of(a, c, b)),
                InformationValue.roles(List.of(b, a, c)), InformationValue.roles(List.of(b, c, a)),
                InformationValue.roles(List.of(c, a, b)), InformationValue.roles(List.of(c, b, a)));
        });
    }
}
