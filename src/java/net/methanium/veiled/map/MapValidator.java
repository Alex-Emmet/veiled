package net.methanium.veiled.map;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.map.validation.MapDefinitionValidator;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.minecraft.server.MinecraftServer;

/** Compatibility facade for existing commands until they consume reports directly. */
public final class MapValidator {
    private final MapDefinitionValidator definitions = new MapDefinitionValidator();

    public List<String> validate(MapDefinition map, int playerCount, GameConfig config) {
        return validateMatch(null, map, playerCount, config);
    }

    public List<String> validateMatch(MinecraftServer server, MapDefinition map, int playerCount, GameConfig config) {
        List<String> errors = new ArrayList<>(messages(definitions.validate(map).issues()));
        if (map == null) return errors;
        if (map.playerSlots().size() < playerCount) errors.add("Map has fewer player slots than required");
        if (map.executionPositions().size() < config.configuredExecutionSlots()) errors.add("Not enough execution positions");
        return errors;
    }

    public List<String> validateDefinition(MapDefinition map) {
        return messages(definitions.validate(map).issues());
    }

    private static List<String> messages(List<ValidationIssue> issues) {
        return issues.stream().map(ValidationIssue::message).toList();
    }
}
