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

    public MapRepository(MapStore store, MapValidationService validation) {
        this.store = store;
        this.validation = validation;
        compatibility = new MapCompatibilityAnalyzer(validation);
        reload();
    }

    public ValidationReport validateMatch(MapDefinition map, int playerCount, GameConfig config, WorldState worldState) {
        return validation.validateMatch(map, playerCount, config, worldState);
    }

<<<<<<< HEAD
    public MapCompatibilityReport analyzeCompatibility(MapDefinition map, int playerCount, GameConfig config, WorldState worldState) {
=======
    public MapCompatibilityReport analyzeCompatibility(MapDefinition map, int playerCount, GameConfig config) {
        return analyzeCompatibility(map, playerCount, config, WorldState.UNLOADED);
    }

    public MapCompatibilityReport analyzeCompatibility(MapDefinition map, int playerCount, GameConfig config,
            WorldState worldState) {
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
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

    public void reload() {
        maps.clear();
        try {
            for (MapDefinition map : store.loadAll()) maps.put(map.id(), map);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to load Veiled maps", exception);
        }
    }

    public void save(MapDefinition map) {
        try {
            store.save(map);
            maps.put(map.id(), map);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to save map " + map.id(), exception);
        }
    }

}
