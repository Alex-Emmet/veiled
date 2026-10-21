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
    private final Map<String, MapDefinition> drafts = new LinkedHashMap<>();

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

    public MapDefinition getDraft(String id) { return drafts.get(id); }

    public MapDefinition getEditable(String id) {
        MapDefinition map = maps.get(id), draft = drafts.get(id);
        return draft != null && (map == null || draft.revision() > map.revision()) ? draft : map;
    }

    public MapDefinition requireEditable(String id) {
        MapDefinition map = getEditable(id);
        if (map == null) throw net.methanium.veiled.server.VeiledOperationException.translated("error.veiled.map.unknown_id", id);
        return map;
    }

    public Collection<MapDefinition> editableMaps() {
        Map<String, MapDefinition> editable = new LinkedHashMap<>(maps);
        drafts.keySet().forEach(id -> editable.put(id, getEditable(id)));
        return List.copyOf(editable.values());
    }

    public MapDefinition require(String id) {
        MapDefinition map = maps.get(id);
        if (map == null) throw net.methanium.veiled.server.VeiledOperationException.translated("error.veiled.map.unknown_id", id);
        return map;
    }

    public Collection<MapDefinition> all() { return List.copyOf(maps.values()); }

    public List<MapDefinition> persistedDefinitions(String id) {
        try { return store.persistedDefinitions(id); }
        catch (IOException failure) { throw new IllegalStateException("Cannot inspect committed map " + id, failure); }
    }
    public MapDefinition getLegacy(String id) { return legacyMaps.get(id); }
    public MapDefinition requireLegacy(String id) {
        MapDefinition map = legacyMaps.get(id);
        if (map == null) throw net.methanium.veiled.server.VeiledOperationException.translated("error.veiled.map.unknown_id", id);
        return map;
    }
    public Collection<MapDefinition> legacyMaps() { return List.copyOf(legacyMaps.values()); }
    public boolean hasLegacyMaps() { return !legacyMaps.isEmpty(); }

    public MapDefinition requireForMigration(String id) {
        MapDefinition current = maps.get(id);
        if (current != null && MapDefinitionMigration.isLegacyWorldReference(current)) return current;
        MapDefinition legacy = legacyMaps.get(id);
        if (legacy != null) return legacy;
        throw net.methanium.veiled.server.VeiledOperationException.translated("error.veiled.map.migration_unavailable", id);
    }

    public boolean templateUsedByOtherMap(String templateId, String mapId) {
        return java.util.stream.Stream.concat(maps.values().stream(), drafts.values().stream()).anyMatch(map -> !map.id().equals(mapId)
            && map.worldTemplateId().equals(templateId));
    }

    public void reload() {
        MapStore.LoadedMaps loaded;
        try {
            loaded = store.loadAll();
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to load Veiled maps", exception);
        }
        Map<String, MapDefinition> nextMaps = new LinkedHashMap<>();
        Map<String, MapDefinition> nextLegacy = new LinkedHashMap<>();
        for (MapDefinition map : loaded.current()) {
            if (nextMaps.putIfAbsent(map.id(), map) != null) {
                throw new IllegalStateException("Duplicate loaded map ID: " + map.id());
            }
        }
        for (MapDefinition map : loaded.legacy()) {
            if (nextLegacy.putIfAbsent(map.id(), map) != null || nextMaps.containsKey(map.id())) {
                throw new IllegalStateException("Duplicate loaded map ID: " + map.id());
            }
        }
        maps.clear();
        maps.putAll(nextMaps);
        legacyMaps.clear();
        legacyMaps.putAll(nextLegacy);
        drafts.clear();
        for (MapDefinition draft : loaded.drafts()) {
            MapDefinition published = maps.get(draft.id());
            if (published == null || draft.revision() > published.revision()) drafts.put(draft.id(), draft);
        }
    }

    public void save(MapDefinition map) {
        try {
            store.save(map);
            maps.put(map.id(), map);
            legacyMaps.remove(map.id());
            drafts.remove(map.id());
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to save map " + map.id(), exception);
        }
    }

    public void delete(String id) {
        requireEditable(id);
        try { store.delete(id); }
        catch (IOException failure) { throw new IllegalStateException("Unable to delete map " + id, failure); }
        maps.remove(id);
        drafts.remove(id);
    }

    public void saveDraft(MapDefinition map) {
        try {
            store.saveDraft(map);
            drafts.put(map.id(), map);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to save draft " + map.id(), exception);
        }
    }

}
