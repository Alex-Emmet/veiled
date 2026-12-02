package net.methanium.veiled.game.content.role.definition;

import java.util.Objects;
import java.util.Set;
import net.methanium.veiled.game.content.ContentCatalog;

public record PublicRoleExpansion(PrerequisiteScope prerequisiteScope, Set<String> producedRoleIds,
        Set<String> requiredRoleIds, Set<RoleArchetype> anyRequiredArchetype) {
    public enum PrerequisiteScope { CONFIGURED, REACHABLE }

    public PublicRoleExpansion {
        Objects.requireNonNull(prerequisiteScope);
        producedRoleIds = Set.copyOf(producedRoleIds);
        requiredRoleIds = Set.copyOf(requiredRoleIds);
        anyRequiredArchetype = Set.copyOf(anyRequiredArchetype);
    }

    public boolean enabled(ContentCatalog content, String ownerRoleId, Set<String> configured, Set<String> reachable) {
        Set<String> prerequisites = switch (prerequisiteScope) {
            case CONFIGURED -> configured;
            case REACHABLE -> reachable;
        };
        return prerequisites.contains(ownerRoleId)
            && prerequisites.containsAll(requiredRoleIds)
            && (anyRequiredArchetype.isEmpty() || prerequisites.stream().map(content::role)
                .anyMatch(role -> anyRequiredArchetype.contains(role.archetype())));
    }
}
