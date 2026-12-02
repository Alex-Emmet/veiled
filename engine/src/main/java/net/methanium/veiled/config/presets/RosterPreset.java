package net.methanium.veiled.config.presets;

import java.util.Map;
import java.util.Set;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;

public record RosterPreset(String id, PresetMode mode, Map<Integer, RosterCounts> countsByPlayerCount,
        Set<String> configuredRoleIds, int minimumStability) {
    public RosterPreset {
        countsByPlayerCount = Map.copyOf(countsByPlayerCount);
        configuredRoleIds = Set.copyOf(configuredRoleIds);
    }

    public static RosterPreset explicit(String id, Map<Integer, RosterCounts> counts, Set<String> roles) {
        return new RosterPreset(id, PresetMode.EXPLICIT, counts, roles, 0);
    }

    public static RosterPreset auto(String id, Map<Integer, RosterCounts> counts, int minimumStability,
            Set<String> supplements) {
        return new RosterPreset(id, PresetMode.AUTO, counts, supplements, minimumStability);
    }

    public boolean supports(int playerCount) { return countsByPlayerCount.containsKey(playerCount); }

    public RosterCounts countsFor(int playerCount) {
        RosterCounts result = countsByPlayerCount.get(playerCount);
        if (result == null) throw new IllegalArgumentException("Preset " + id + " does not support " + playerCount + " players");
        return result;
    }

    public RosterPreset(String id, Map<Integer, RosterCounts> counts, Set<String> roles) {
        this(id, PresetMode.EXPLICIT, counts, roles, 0);
    }

    public int minimumPlayers() { return countsByPlayerCount.keySet().stream().min(Integer::compareTo).orElse(0); }
    public int maximumPlayers() { return countsByPlayerCount.keySet().stream().max(Integer::compareTo).orElse(0); }
}
