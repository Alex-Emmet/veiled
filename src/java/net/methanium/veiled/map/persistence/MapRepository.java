package net.methanium.veiled.map.persistence;

import net.methanium.veiled.map.model.MapIds;


import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.MapCompatibilityAnalyzer;
import net.methanium.veiled.map.publication.MapCompatibilityReport;
import net.methanium.veiled.map.publication.MapValidationService;

import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.map.validation.ValidationReport;
import net.methanium.veiled.infrastructure.world.WorldState;

public final class MapRepository {
    private final MapValidationService validation;
    private final MapCompatibilityAnalyzer compatibility;
    private final MapStore store;
    private final Map<String, MapDefinition> maps = new LinkedHashMap<>();
    private final Map<String, MapDefinition> legacyMaps = new LinkedHashMap<>();
    private final Map<String, MapDefinition> drafts = new LinkedHashMap<>();
    private final Map<String, MapDefinition> repairableMaps = new LinkedHashMap<>();
    private List<MapDefinition> publishedSnapshot;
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
        if (map == null) throw new MapStorageException(MapStorageException.Kind.NOT_FOUND, id, null);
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
        return map != null && MapIds.valid(map.id())
            && map.displayName() != null && map.worldTemplateId() != null
            && map.worldTemplateId().matches("[a-z0-9_-]+") && map.playArea() != null
            && map.verticalBounds() != null && map.gameDefaults() != null && map.revision() >= 1
            && !MapDefinitionMigration.isLegacyWorldReference(map);
    }

    public MapDefinition require(String id) {
        MapDefinition map = maps.get(id);
        if (map == null) throw new MapStorageException(MapStorageException.Kind.NOT_FOUND, id, null);
        return map;
    }

    public Collection<MapDefinition> all() {
        if (publishedSnapshot == null) publishedSnapshot = List.copyOf(maps.values());
        return publishedSnapshot;
    }

    public List<MapDefinition> persistedDefinitions(String id) {
        try { return store.persistedDefinitions(id); }
        catch (IOException failure) { throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, id, failure); }
    }
    public List<MapStore.PersistedMapIdentity> persistedIdentities(String id) {
        try { return store.persistedIdentities(id); }
        catch (IOException failure) { throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, id, failure); }
    }
    public MapDefinition getLegacy(String id) { return legacyMaps.get(id); }
    public MapDefinition requireLegacy(String id) {
        MapDefinition map = legacyMaps.get(id);
        if (map == null) throw new MapStorageException(MapStorageException.Kind.NOT_FOUND, id, null);
        return map;
    }
    public Collection<MapDefinition> legacyMaps() { return List.copyOf(legacyMaps.values()); }
    public boolean hasLegacyMaps() { return !legacyMaps.isEmpty(); }

    public MapDefinition requireForMigration(String id) {
        MapDefinition current = maps.get(id);
        if (current != null && MapDefinitionMigration.isLegacyWorldReference(current)) return current;
        MapDefinition legacy = legacyMaps.get(id);
        if (legacy != null) return legacy;
        throw new MapStorageException(MapStorageException.Kind.MIGRATION_UNAVAILABLE, id, null);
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
            throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, "", exception);
        }
        installLoaded(loaded);
    }

    public MapRepository detachedCopy() { return new MapRepository(store, validation); }

    public MapStore.LoadedMaps loadDetached() throws IOException { return store.loadAll(); }

    public void installLoaded(MapStore.LoadedMaps loaded) {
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
        publishedSnapshot = null;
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

    public void installScoped(MapStore.LoadedMaps loaded, String id) {
        maps.remove(id); legacyMaps.remove(id); drafts.remove(id); repairableMaps.remove(id);
        loaded.current().stream().filter(map -> map.id().equals(id)).forEach(map -> maps.put(id, map));
        publishedSnapshot = null;
        loaded.legacy().stream().filter(map -> map.id().equals(id)).forEach(map -> legacyMaps.put(id, map));
        loaded.drafts().stream().filter(map -> map.id().equals(id))
            .filter(map -> !maps.containsKey(id) || map.revision() > maps.get(id).revision()).forEach(map -> drafts.put(id, map));
        var problems = loaded.problems().stream().filter(problem -> problem.id().equals(id)).toList();
        for (var problem : problems) {
            var parsed = problem.parsed();
            if (structurallyEditable(parsed)) repairableMaps.compute(id, (key, old) ->
                old == null || parsed.revision() > old.revision() ? parsed : old);
        }
        loadProblems = java.util.stream.Stream.concat(loadProblems.stream().filter(problem -> !problem.id().equals(id)), problems.stream()).toList();
    }

    public record PersistedDefinition(MapDefinition definition, boolean draft) {}
    public PersistedDefinition persistDefinition(MapDefinition map, boolean draft) throws IOException {
        if (draft) store.saveDraft(map); else store.save(map);
        return new PersistedDefinition(map, draft);
    }
    public void installPersisted(PersistedDefinition receipt) {
        var map = receipt.definition();
        if (receipt.draft()) {
            drafts.put(map.id(), map);
            repairableMaps.compute(map.id(), (id, previous) -> previous == null || map.revision() >= previous.revision() ? map : previous);
            clearProblemsFor(map.id(), "draft.json");
        } else {
            maps.put(map.id(), map); legacyMaps.remove(map.id()); drafts.remove(map.id()); repairableMaps.remove(map.id());
            publishedSnapshot = null;
            clearProblemsFor(map.id(), "map.json"); clearProblemsFor(map.id(), "draft.json");
        }
    }
    public void save(MapDefinition map) {
        try { installPersisted(persistDefinition(map, false)); }
        catch (IOException failure) { throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, map.id(), failure); }
    }

    public void delete(String id) {
        delete(id, null);
    }

    public void delete(String id, String quarantineId) {
        requireEditable(id);
        persistDelete(id, quarantineId);
        installDeleted(id);
    }

    public void persistDelete(String id, String quarantineId) {
        try {
            if (quarantineId == null) store.delete(id);
            else store.quarantineDelete(id, quarantineId);
        }
        catch (IOException failure) { throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, id, failure); }
    }

    public void installDeleted(String id) {
        if (maps.remove(id) != null) publishedSnapshot = null;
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
        catch (IOException failure) { throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, id, failure); }
    }

    public void saveDraft(MapDefinition map) {
        try { installPersisted(persistDefinition(map, true)); }
        catch (IOException failure) { throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, map.id(), failure); }
    }

    private void clearProblemsFor(String id, String filename) {
        loadProblems = loadProblems.stream().filter(problem ->
            !problem.id().equals(id) || !problem.filename().equals(filename)).toList();
    }

}
