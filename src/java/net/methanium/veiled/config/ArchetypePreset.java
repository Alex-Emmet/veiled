package net.methanium.veiled.config;

import java.util.Map;
import java.util.Set;

import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RoleCatalog;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;

public record ArchetypePreset(
    String id,
    PresetMode mode,
    Map<Integer, RosterCounts> countsByPlayerCount,
    Set<String> explicitRoleIds,
    int minimumStability
) {
    public ArchetypePreset {
        countsByPlayerCount = Map.copyOf(countsByPlayerCount);
        explicitRoleIds = Set.copyOf(explicitRoleIds);
    }

    public ArchetypePreset(String id, Map<Integer, RosterCounts> counts, Set<String> roleIds) {
        this(id, PresetMode.EXPLICIT, counts, roleIds, 0);
    }

    public Set<String> possibleRoleIds() {
        if (mode == PresetMode.EXPLICIT) return explicitRoleIds;
        return RoleRegistry.all().stream()
            .filter(role -> role.catalog() == RoleCatalog.PRODUCTION)
            .filter(role -> role.scores().stability() >= Math.max(3, minimumStability))
            .map(RoleDefinition::id)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public boolean supports(int playerCount) {
        return countsByPlayerCount.containsKey(playerCount);
    }

    public RosterCounts countsFor(int playerCount) {
        RosterCounts counts = countsByPlayerCount.get(playerCount);
        if (counts == null) throw new IllegalArgumentException(
            "Preset " + id + " does not support " + playerCount + " players");
        return counts;
    }

    public int minimumPlayers() {
        return countsByPlayerCount.keySet().stream().min(Integer::compareTo).orElse(0);
    }

    public int maximumPlayers() {
        return countsByPlayerCount.keySet().stream().max(Integer::compareTo).orElse(0);
    }

    private RosterCounts representativeCounts() {
        return countsByPlayerCount.values().stream().findFirst().orElse(new RosterCounts(0, 0, 0, 0));
    }

    public int villagers() { return representativeCounts().villagers(); }
    public int burdeners() { return representativeCounts().burdeners(); }
    public int accomplices() { return representativeCounts().accomplices(); }
    public int instigators() { return representativeCounts().instigators(); }
}
