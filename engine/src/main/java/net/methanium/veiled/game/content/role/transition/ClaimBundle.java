package net.methanium.veiled.game.content.role.transition;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

public record ClaimBundle(ClaimEntitlement entitlement, List<String> roleIds) {
    public ClaimBundle {
        Objects.requireNonNull(entitlement);
        roleIds = List.copyOf(roleIds);
        if (new HashSet<>(roleIds).size() != roleIds.size())
            throw new IllegalArgumentException("Duplicate role in claim bundle");
    }
}
