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
    private final Map<String, MapDefinition> repairableMaps = new LinkedHashMap<>();
    private List<MapStore.MapLoadProblem> loadProblems = List.of();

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

    public ValidationReport validateDefinition(MapDefinition map, boolean includeCartography) {
        return validation.validateDefinition(map, includeCartography);
    }

    public ValidationReport validateDefinition(MapDefinition map) {
        return validation.validateDefinition(map);
    }

    public MapDefinition get(String id) { return maps.get(id); }

    public MapDefinition getDraft(String id) { return drafts.get(id); }

    public MapDefinition getEditable(String id) {
        MapDefinition selected = maps.get(id);
        MapDefinition draft = drafts.get(id);
        if (draft != null && (selected == null || draft.revision() > selected.revision())) selected = draft;
        MapDefinition repairable = repairableMaps.get(id);
        if (repairable != null && (selected == null || repairable.revision() > selected.revision())) selected = repairable;
        return selected;
    }

    public MapDefinition requireEditable(String id) {
        MapDefinition map = getEditable(id);
        if (map == null) throw net.methanium.veiled.server.VeiledOperationException.translated("error.veiled.map.unknown_id", id);
        return map;
    }

    public Collection<MapDefinition> editableMaps() {
        var ids = new java.util.LinkedHashSet<String>();
        ids.addAll(maps.keySet());
        ids.addAll(drafts.keySet());
        ids.addAll(repairableMaps.keySet());
        return ids.stream().map(this::getEditable).toList();
    }

    public List<MapStore.MapLoadProblem> loadProblems() { return loadProblems; }

    public long validDraftCount() { return drafts.size(); }

    public boolean hasKnownId(String id) {
        return maps.containsKey(id) || drafts.containsKey(id) || legacyMaps.containsKey(id)
            || loadProblems.stream().anyMatch(problem -> problem.id().equals(id));
    }

    private static boolean structurallyEditable(MapDefinition map) {
        return map != null && map.id() != null && map.id().matches("[a-z0-9_-]+")
            && map.displayName() != null && map.worldTemplateId() != null
            && map.worldTemplateId().matches("[a-z0-9_-]+") && map.playArea() != null
            && map.verticalBounds() != null && map.gameDefaults() != null && map.revision() >= 1
            && !MapDefinitionMigration.isLegacyWorldReference(map);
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
    public List<MapStore.PersistedMapIdentity> persistedIdentities(String id) {
        try { return store.persistedIdentities(id); }
        catch (IOException failure) { throw new IllegalStateException("Cannot inspect map identity " + id, failure); }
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
        return java.util.stream.Stream.of(maps.values(), drafts.values(), repairableMaps.values(), legacyMaps.values())
            .flatMap(Collection::stream)
            .anyMatch(map -> !map.id().equals(mapId) && java.util.Objects.equals(map.worldTemplateId(), templateId));
    }

    public boolean referencesTemplate(String templateId) {
        return java.util.stream.Stream.of(maps.values(), drafts.values(), repairableMaps.values(), legacyMaps.values())
            .flatMap(Collection::stream)
            .anyMatch(map -> java.util.Objects.equals(map.worldTemplateId(), templateId));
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
        Map<String, MapDefinition> nextRepairable = new LinkedHashMap<>();
        for (var problem : loaded.problems()) {
            MapDefinition map = problem.parsed();
            if (!structurallyEditable(map)) continue;
            MapDefinition previous = nextRepairable.get(map.id());
            if (previous == null || map.revision() > previous.revision()) nextRepairable.put(map.id(), map);
        }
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
        repairableMaps.clear();
        repairableMaps.putAll(nextRepairable);
        loadProblems = List.copyOf(loaded.problems());
    }

    public void save(MapDefinition map) {
        try {
            store.save(map);
            maps.put(map.id(), map);
            legacyMaps.remove(map.id());
            drafts.remove(map.id());
            repairableMaps.remove(map.id());
            clearProblemsFor(map.id(), "map.json");
            clearProblemsFor(map.id(), "draft.json");
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to save map " + map.id(), exception);
        }
    }

    public void delete(String id) {
        delete(id, null);
    }

    public void delete(String id, String quarantineId) {
        requireEditable(id);
        try {
            if (quarantineId == null) store.delete(id);
            else store.quarantineDelete(id, quarantineId);
        }
        catch (IOException failure) { throw new IllegalStateException("Unable to delete map " + id, failure); }
        maps.remove(id);
        drafts.remove(id);
        legacyMaps.remove(id);
        repairableMaps.remove(id);
        loadProblems = loadProblems.stream().filter(problem -> !problem.id().equals(id)).toList();
    }

    public boolean metadataDirectoryExists(String id) { return store.metadataDirectoryExists(id); }

    public boolean deletionQuarantineExists(String id, String quarantineId) {
        return store.deletionQuarantineExists(id, quarantineId);
    }

    public void removeDeletionQuarantine(String id, String quarantineId) {
        try { store.removeDeletionQuarantine(id, quarantineId); }
        catch (IOException failure) { throw new IllegalStateException("Unable to remove deleted metadata for " + id, failure); }
    }

    public void saveDraft(MapDefinition map) {
        try {
            store.saveDraft(map);
            drafts.put(map.id(), map);
            repairableMaps.compute(map.id(), (id, previous) -> previous == null || map.revision() >= previous.revision() ? map : previous);
            clearProblemsFor(map.id(), "draft.json");
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to save draft " + map.id(), exception);
        }
    }

    private void clearProblemsFor(String id, String filename) {
        loadProblems = loadProblems.stream().filter(problem ->
            !problem.id().equals(id) || !problem.filename().equals(filename)).toList();
    }

}
