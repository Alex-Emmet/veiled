package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;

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
    public List<InformationValue> enumerate() {
        // Keep the existing filter after InformationValue canonicalization.
        return InformationDomains.enumerateLookoutTriples(roles).stream()
            .filter(value -> value.roleIds().stream().anyMatch(possibleTargetRoles::contains))
            .toList();
    }
}
