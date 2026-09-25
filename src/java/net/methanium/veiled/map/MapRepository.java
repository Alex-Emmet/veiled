package net.methanium.veiled.map;

import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.map.validation.ValidationReport;
import net.methanium.veiled.world.WorldState;

public final class MapRepository {
    private final MapValidationService validation;
    private final MapCompatibilityAnalyzer compatibility;
    private final MapStore store;
    private final Map<String, MapDefinition> maps = new LinkedHashMap<>();
    private final Map<String, MapDefinition> legacyMaps = new LinkedHashMap<>();

    public MapRepository(MapStore store, MapValidationService validation) {
        this.store = store;
        this.validation = validation;
        compatibility = new MapCompatibilityAnalyzer(validation);
        reload();
    }

    public ValidationReport validateMatch(MapDefinition map, int playerCount, GameConfig config, WorldState worldState) {
        return validation.validateMatch(map, playerCount, config, worldState);
    }

    public MapCompatibilityReport analyzeCompatibility(MapDefinition map, int playerCount, GameConfig config, WorldState worldState) {
        return compatibility.analyze(map, playerCount, config, worldState);
    }

    public ValidationReport validateDefinition(MapDefinition map) {
        return validation.validateDefinition(map);
    }

    public MapDefinition get(String id) { return maps.get(id); }

    public MapDefinition require(String id) {
        MapDefinition map = maps.get(id);
        if (map == null) throw new IllegalArgumentException("Unknown map: " + id);
        return map;
    }

    public Collection<MapDefinition> all() { return List.copyOf(maps.values()); }
    public MapDefinition getLegacy(String id) { return legacyMaps.get(id); }
    public MapDefinition requireLegacy(String id) {
        MapDefinition map = legacyMaps.get(id);
        if (map == null) throw new IllegalArgumentException("Unknown legacy map: " + id);
        return map;
    }
    public Collection<MapDefinition> legacyMaps() { return List.copyOf(legacyMaps.values()); }

    public MapDefinition requireForMigration(String id) {
        MapDefinition current = maps.get(id);
        if (current != null && MapDefinitionMigration.isLegacyWorldReference(current)) return current;
        MapDefinition legacy = legacyMaps.get(id);
        if (legacy != null) return legacy;
        throw new IllegalArgumentException("Map is not available for migration: " + id);
    }

    public boolean templateUsedByOtherMap(String templateId, String mapId) {
        return maps.values().stream().anyMatch(map -> !map.id().equals(mapId)
            && map.worldTemplateId().equals(templateId));
    }

    public void reload() {
        maps.clear();
        legacyMaps.clear();
        try {
            MapStore.LoadedMaps loaded = store.loadAll();
            for (MapDefinition map : loaded.current()) maps.put(map.id(), map);
            for (MapDefinition map : loaded.legacy()) legacyMaps.put(map.id(), map);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to load Veiled maps", exception);
        }
    }

    public void save(MapDefinition map) {
        try {
            store.save(map);
            maps.put(map.id(), map);
            legacyMaps.remove(map.id());
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to save map " + map.id(), exception);
        }
    }

}
