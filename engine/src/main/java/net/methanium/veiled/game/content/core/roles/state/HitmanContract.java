package net.methanium.veiled.game.content.core.roles.state;

import java.util.List;
import java.util.Set;

public record HitmanContract(List<String> targetRoleIds, Set<String> completedRoleIds) {
    public HitmanContract mergeProgress(HitmanContract other) {
        if (!targetRoleIds.equals(other.targetRoleIds)) throw new IllegalArgumentException("Hitman contracts differ");
        var completed = new java.util.LinkedHashSet<>(completedRoleIds);
        completed.addAll(other.completedRoleIds);
        return new HitmanContract(targetRoleIds, completed);
    }

    public HitmanContract {
        targetRoleIds = List.copyOf(targetRoleIds);
        completedRoleIds = Set.copyOf(completedRoleIds);
        if (targetRoleIds.size() != Set.copyOf(targetRoleIds).size())
            throw new IllegalArgumentException("Hitman contract entries must be unique");
        if (!targetRoleIds.containsAll(completedRoleIds))
            throw new IllegalArgumentException("Completed Hitman entries must belong to the contract");
    }
}
