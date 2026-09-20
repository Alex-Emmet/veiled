package net.methanium.veiled.config;

import java.util.Map;
import java.util.Set;

import net.methanium.veiled.game.role.RosterCounts;

public record ArchetypePreset(
    String id,
    Map<Integer, RosterCounts> countsByPlayerCount,
    Set<String> possibleRoleIds
) {
    public ArchetypePreset {
        countsByPlayerCount = Map.copyOf(countsByPlayerCount);
        possibleRoleIds = Set.copyOf(possibleRoleIds);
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
