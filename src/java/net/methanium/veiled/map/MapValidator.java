package net.methanium.veiled.map;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.config.GameConfig;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

public final class MapValidator {
    public List<String> validate(MapDefinition map, int playerCount, GameConfig config) {
        return validateMatch(null, map, playerCount, config);
    }

    public List<String> validateMatch(MinecraftServer server, MapDefinition map,
            int playerCount, GameConfig config) {
        List<String> errors = validateDefinition(map);
        if (map == null) return errors;
        if (map.houses() == null || map.houses().size() < playerCount) errors.add("Not enough houses");
        if (map.meetingSeats() == null || map.meetingSeats().size() < playerCount) errors.add("Not enough meeting seats");
        if (map.executionPositions() == null || map.executionPositions().isEmpty()) errors.add("No execution positions");
        if (config != null && map.executionPositions() != null
                && map.executionPositions().size() < config.configuredExecutionSlots()) {
            errors.add("Configured execution slots (" + config.configuredExecutionSlots()
                + ") exceed map execution positions (" + map.executionPositions().size() + ")");
        }
        if (server != null && map.levelId() != null) {
            try {
                ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, Identifier.parse(map.levelId()));
                if (server.getLevel(key) == null) errors.add("Map level is not loaded: " + map.levelId());
            } catch (RuntimeException exception) {
                errors.add("Invalid map level: " + map.levelId());
            }
        }
        return errors;
    }

    public List<String> validateDefinition(MapDefinition map) {
        List<String> errors = new ArrayList<>();
        if (map == null) return List.of("Map is missing");
        if (map.id() == null || map.id().isBlank()) errors.add("Map ID missing");
        else if (!map.id().matches("[a-z0-9_-]+")) errors.add("Map ID must use lowercase letters, numbers, '_' or '-'");
        if (map.displayName() == null || map.displayName().isBlank()) errors.add("Map display name missing");
        if (map.levelId() == null || map.levelId().isBlank()) errors.add("Map level missing");
        if (map.waitingSpawn() == null) errors.add("Waiting spawn missing");
        if (map.daySpawn() == null) errors.add("Day spawn missing");
        if (map.candidateBlock() == null) errors.add("Candidate block missing");
        if (map.houses() == null || map.houses().isEmpty()) errors.add("No houses");
        if (map.meetingSeats() == null || map.meetingSeats().isEmpty()) errors.add("No meeting seats");
        if (map.houses() != null && map.meetingSeats() != null
                && map.houses().size() != map.meetingSeats().size()) {
            errors.add("House count must match meeting seat count");
        }
        if (map.executionPositions() == null || map.executionPositions().isEmpty()) errors.add("No execution positions");
        if (map.mapRadius() <= 0) errors.add("Map radius must be positive");
        for (PositionRegion region : regions(map)) {
            if (region == null || region.radius() <= 0) errors.add("All position radii must be positive");
            else if (map.levelId() != null && !map.levelId().equals(region.levelId())) errors.add("Position region uses another level");
        }
        return errors;
    }

    private List<PositionRegion> regions(MapDefinition map) {
        List<PositionRegion> result = new ArrayList<>();
        result.add(map.waitingSpawn());
        result.add(map.daySpawn());
        result.add(map.candidateBlock());
        if (map.houses() != null) result.addAll(map.houses());
        if (map.meetingSeats() != null) result.addAll(map.meetingSeats());
        if (map.executionPositions() != null) result.addAll(map.executionPositions());
        return result;
    }
}
