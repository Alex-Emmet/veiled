package net.methanium.veiled.map.persistence;

import net.methanium.veiled.map.model.MapIds;


import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.publication.MapCompatibilityAnalyzer;
import net.methanium.veiled.map.publication.MapCompatibilityReport;
import net.methanium.veiled.map.publication.MapValidationService;

import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.infrastructure.persistence.h2.H2PhotographRepository;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.validation.ValidationReport;
import net.methanium.veiled.infrastructure.world.WorldState;

public final class MapRepository {
    private final MapValidationService validation;
    private final MapCompatibilityAnalyzer compatibility;
    private final MapStore store;
    private final PathSourceStorage pathSource;
    private final boolean authoring;
    private final boolean managesDraftBackings;
    private final Map<String, MapDefinition> maps = new LinkedHashMap<>();
    private final Map<String, MapDefinition> legacyMaps = new LinkedHashMap<>();
    private final Map<String, MapDefinition> drafts = new LinkedHashMap<>();
    private final Map<String, MapDefinition> repairableMaps = new LinkedHashMap<>();
    private List<MapDefinition> publishedSnapshot;
    private final Map<MapDefinition, CartographyReadLease> draftBackings = new java.util.IdentityHashMap<>();
    private final List<CompletableFuture<Void>> draftReleases = new java.util.ArrayList<>();
    private List<MapStore.MapLoadProblem> loadProblems = List.of();
    private volatile DeletionRecoveryReport deletionState = new DeletionRecoveryReport(List.of(), java.util.Map.of(), List.of());

    public MapRepository(MapStore store, MapValidationService validation) {
        this(store, validation, null);
    }

    public MapRepository(MapStore store, MapValidationService validation, PathSourceStorage pathSource) {
        this(store, validation, pathSource, true);
    }

    public MapRepository(MapStore store, MapValidationService validation, PathSourceStorage pathSource, boolean authoring) {
        this(store, validation, pathSource, authoring, true);
    }

    private MapRepository(MapStore store, MapValidationService validation, PathSourceStorage pathSource,
            boolean authoring, boolean managesDraftBackings) {
        this.store = store;
        this.validation = validation;
        this.pathSource = pathSource;
        this.authoring = authoring;
        this.managesDraftBackings = managesDraftBackings;
        compatibility = new MapCompatibilityAnalyzer(validation);
        reload();
    }

    public boolean reserveFork(PathSourceStorage.ForkRequest request) throws IOException {
        requireDeletionIdentitiesAvailable(request.target(), request.target());
        return requirePathSource().reserveFork(request);
    }

    public PathSourceStorage.ForkReceipt persistFork(PathSourceStorage.ForkRequest request,
            net.methanium.veiled.infrastructure.world.PublishedMatchSource source,
            net.methanium.veiled.infrastructure.world.storage.IoCancellation cancellation) throws IOException {
        requireDeletionIdentitiesAvailable(request.target(), request.target());
        return requirePathSource().persistFork(request, source, cancellation);
    }

    public void installFork(PathSourceStorage.ForkReceipt receipt) throws IOException {
        requirePathSource().adoptFork(receipt);
    }

    public Optional<PathSourceRepository.Revision> pathSourceHead(String mapId) {
        return pathSource == null || mapId == null ? Optional.empty() : pathSource.head(mapId);
    }

    public Optional<PathSourceStorage.Publication> sourcePublication(String mapId) {
        return pathSource == null || mapId == null ? Optional.empty() : pathSource.published(mapId);
    }

    public Optional<PathSourceStorage.CatalogueEntry> sourceCatalogueEntry(String mapId) {
        return pathSource == null || mapId == null ? Optional.empty() : pathSource.catalogueEntry(mapId);
    }

    public Collection<PathSourceStorage.CatalogueEntry> sourceCatalogueEntries() {
        return pathSource == null ? List.of() : pathSource.catalogueEntries();
    }

    public Collection<PathSourceStorage.CatalogueEntry> sourceVerificationEntries() {
        return pathSource == null ? List.of() : pathSource.verificationEntries();
    }

    public PathSourceStorage.Verification verifyPublication(PathSourceStorage.PublicationIdentity identity)
            throws java.sql.SQLException, java.io.InterruptedIOException {
        return requirePathSource().verifyPublication(identity);
    }

    public boolean setPublicationVerificationInProgress(PathSourceStorage.PublicationIdentity identity, boolean inProgress) {
        return requirePathSource().setVerificationInProgress(identity, inProgress);
    }

    public boolean settlePublicationVerification(PathSourceStorage.PublicationIdentity identity, PathSourceStorage.Verification result) {
        boolean changed = requirePathSource().settleVerification(identity, result);
        if (changed) publishedSnapshot = null;
        return changed;
    }

    public boolean usesWritableSource(String mapId) {
        return authoring && pathSource != null && !isRetired(mapId)
            && (pathSourceHead(mapId).isPresent() || !store.metadataDirectoryExists(mapId));
    }

    public boolean isRetired(String id) { return pathSource != null && pathSource.retired(id); }

    public PathSourceRepository.Revision ensureWritableSource(MapDefinition definition) throws IOException {
        requireDeletionIdentitiesAvailable(definition.id(), definition.worldTemplateId());
        if (!usesWritableSource(definition.id())) throw new IOException("Map still uses legacy storage: " + definition.id());
        return requirePathSource().ensureSource(definition);
    }

    public PathSourceRepository.View pinPathSource(PathSourceRepository.Revision revision) {
        return requirePathSource().pin(revision);
    }

    public PathSourceRepository.View currentPathSource(PathSourceRepository.Revision revision) {
        return requirePathSource().current(revision);
    }

    public Optional<PublicationRepository> publications() {
        return pathSource == null ? Optional.empty() : Optional.of(pathSource.publications());
    }

    public H2PhotographRepository photographs() {
        return requirePathSource().photographs();
    }

    public WorldIoExecutor.Submission<PathSourceRepository.Attempt> editPathSource(String mapId,
            PathSourceRepository.Operation edit, int maxChanges) {
        return requirePathSource().edit(mapId, edit, maxChanges);
    }

    public WorldIoExecutor.Submission<Optional<PathSourceRepository.Outcome>> pathSourceOutcome(String mapId,
            PathSourceRepository.Operation edit) {
        return requirePathSource().outcome(mapId, edit);
    }

    public WorldIoExecutor.Submission<net.methanium.veiled.infrastructure.persistence.h2.SourceRetentionService.Report> observeSourceRetention() {
        return requirePathSource().observeRetention();
    }

    public CompletableFuture<Void> closePathSource() {
        retireDraftBackings(null);
        var files = CompletableFuture.allOf(draftReleases.toArray(CompletableFuture[]::new));
        return pathSource == null ? files : CompletableFuture.allOf(files, pathSource.close());
    }

    private PathSourceStorage requirePathSource() {
        if (pathSource == null) throw new PathSourceRepository.RepositoryFailure("Source storage is unavailable");
        return pathSource;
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

    public MapDefinition get(String id) {
        return usesSourceDraft(id) ? pathSource.publication(id).orElse(null) : maps.get(id);
    }

    public MapDefinition getDraft(String id) {
        if (usesSourceDraft(id)) {
            var ready = pathSource.published(id).orElse(null);
            return pathSource.draft(id).filter(draft -> ready == null || ready.definition().revision() < draft.revision()).orElse(null);
        }
        return drafts.get(id);
    }

    public MapDefinition getEditable(String id) {
        MapDefinition selected = get(id);
        if (usesSourceDraft(id)) {
            var draft = getDraft(id);
            return draft != null ? draft : selected;
        }
        if (selected == null) selected = maps.get(id);
        MapDefinition draft = drafts.get(id);
        if (draft != null && (selected == null || draft.revision() > selected.revision())) selected = draft;
        MapDefinition repairable = repairableMaps.get(id);
        if (repairable != null && (selected == null || repairable.revision() > selected.revision())) selected = repairable;
        return selected;
    }

    public CartographyReadLease retainCartography(MapDefinition definition) {
        if (usesSourceDraft(definition.id())) return pathSource.retainDraftCartography(definition);
        var backing = draftBackings.get(definition);
        return backing == null ? CartographyReadLease.retainDocument(definition.cartography()) : backing.retain();
    }

    public MapDefinition requireEditable(String id) {
        MapDefinition map = getEditable(id);
        if (map == null) throw new MapStorageException(MapStorageException.Kind.NOT_FOUND, id, null);
        return map;
    }

    public Collection<MapDefinition> editableMaps() {
        var ids = new java.util.LinkedHashSet<String>();
        ids.addAll(maps.keySet());
        if (pathSource != null) {
            pathSource.catalogue().forEach(map -> ids.add(map.id()));
            pathSource.drafts().forEach(map -> ids.add(map.id()));
        }
        ids.addAll(drafts.keySet());
        ids.addAll(repairableMaps.keySet());
        return ids.stream().map(this::getEditable).filter(java.util.Objects::nonNull).toList();
    }

    public List<MapStore.MapLoadProblem> loadProblems() {
        return loadProblems.stream().filter(problem -> !isRetired(problem.id())).toList();
    }

    public long validDraftCount() { return editableMaps().stream().filter(map -> getDraft(map.id()) != null).count(); }

    public boolean hasUnresolvedDeletion(String mapId, String templateId) {
        var state = deletionState;
        return state.blocked(mapId) || state.entries().values().stream().anyMatch(entry -> entry.templateId().equals(templateId));
    }

    public boolean deletionJournalUnavailable() { return !deletionState.journalProblems().isEmpty(); }

    public void requireDeletionIdentitiesAvailable(String mapId, String templateId) {
        if (hasUnresolvedDeletion(mapId, templateId)) {
            throw net.methanium.veiled.server.runtime.VeiledOperationException.translated("error.veiled.map.duplicate_id", mapId);
        }
    }

    public java.util.Map<String, DeletionRecoveryReport.Entry> retainedDeletions() { return deletionState.entries(); }

    public void retainDeletion(String mapId, String templateId, String quarantineId) {
        var entries = new LinkedHashMap<>(deletionState.entries());
        entries.put(mapId, new DeletionRecoveryReport.Entry(mapId, templateId, quarantineId,
            DeletionRecoveryReport.Disposition.RETAINED, false, DeletionRecoveryReport.Blocker.OUTCOME_UNKNOWN));
        deletionState = new DeletionRecoveryReport(List.of(), entries, deletionState.journalProblems());
    }

    public void installDeletionRecovery(DeletionRecoveryReport report) {
        var entries = new LinkedHashMap<>(deletionState.entries());
        report.entries().forEach((id, entry) -> {
            if (entry.disposition() == DeletionRecoveryReport.Disposition.RETAINED) entries.put(id, entry);
            else entries.remove(id);
        });
        deletionState = new DeletionRecoveryReport(List.of(), entries, report.journalProblems());
    }

    public boolean hasKnownId(String id) {
        return deletionState.blocked(id) || isRetired(id) || pathSourceHead(id).isPresent()
            || getEditable(id) != null || maps.containsKey(id) || drafts.containsKey(id) || legacyMaps.containsKey(id)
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
        MapDefinition map = get(id);
        if (map == null) throw new MapStorageException(MapStorageException.Kind.NOT_FOUND, id, null);
        return map;
    }

    public Collection<MapDefinition> all() {
        if (publishedSnapshot == null) {
            var visible = new java.util.ArrayList<MapDefinition>();
            maps.forEach((id, map) -> { if (!usesSourceDraft(id)) visible.add(map); });
            if (pathSource != null) visible.addAll(pathSource.catalogue());
            publishedSnapshot = List.copyOf(visible);
        }
        return pathSource == null ? publishedSnapshot : publishedSnapshot.stream().filter(map -> !isRetired(map.id())).toList();
    }

    boolean matchesPersistedDefinition(MapDefinition expected) {
        try {
            String id = expected.id();
            if (usesWritableSource(id) || usesSourceDraft(id)) {
                if (pathSource.persistedPublication(id).filter(expected::equals).isPresent()) return true;
                try (var draft = pathSource.openPersistedDraft(id).orElse(null)) {
                    return draft != null && expected.equals(draft.definition());
                }
            }
            return store.matchesPersistedDefinition(expected);
        } catch (IOException failure) {
            throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, expected.id(), failure);
        }
    }

    public List<MapStore.PersistedMapIdentity> persistedIdentities(String id) {
        try {
            if (usesWritableSource(id) || usesSourceDraft(id)) {
                var identities = new java.util.ArrayList<MapStore.PersistedMapIdentity>();
                pathSource.persistedPublication(id).ifPresent(map -> identities.add(persistedIdentity(map, "map.json")));
                try (var draft = pathSource.openPersistedDraft(id).orElse(null)) {
                    if (draft != null) identities.add(persistedIdentity(draft.definition(), "draft.json"));
                }
                return List.copyOf(identities);
            }
            return store.persistedIdentities(id);
        }
        catch (IOException failure) { throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, id, failure); }
    }
    public MapDefinition getLegacy(String id) { return isRetired(id) ? null : legacyMaps.get(id); }
    public MapDefinition requireLegacy(String id) {
        MapDefinition map = getLegacy(id);
        if (map == null) throw new MapStorageException(MapStorageException.Kind.NOT_FOUND, id, null);
        return map;
    }
    public Collection<MapDefinition> legacyMaps() { return legacyMaps.values().stream().filter(map -> !isRetired(map.id())).toList(); }
    public boolean hasLegacyMaps() { return legacyMaps.keySet().stream().anyMatch(id -> !isRetired(id)); }

    public MapDefinition requireForMigration(String id) {
        MapDefinition current = isRetired(id) ? null : maps.get(id);
        if (current != null && MapDefinitionMigration.isLegacyWorldReference(current)) return current;
        MapDefinition legacy = getLegacy(id);
        if (legacy != null) return legacy;
        throw new MapStorageException(MapStorageException.Kind.MIGRATION_UNAVAILABLE, id, null);
    }

    public boolean templateUsedByOtherMap(String templateId, String mapId) {
        return templateReference(templateId, mapId) == PathSourceStorage.TemplateReference.SHARED;
    }

    public DeletionRecoveryReport.Blocker templateDeletionBlocker(String templateId, String mapId) {
        return switch (templateReference(templateId, mapId)) {
            case SHARED -> DeletionRecoveryReport.Blocker.TEMPLATE_REFERENCE;
            case UNVERIFIED -> DeletionRecoveryReport.Blocker.MAP_METADATA;
            case NONE -> null;
        };
    }

    private PathSourceStorage.TemplateReference templateReference(String templateId, String mapId) {
        if (knownDefinitions().anyMatch(map -> !map.id().equals(mapId) && java.util.Objects.equals(map.worldTemplateId(), templateId))) {
            return PathSourceStorage.TemplateReference.SHARED;
        }
        return pathSource == null ? PathSourceStorage.TemplateReference.NONE : pathSource.templateReference(templateId, mapId);
    }

    public boolean referencesTemplate(String templateId) {
        return templateDeletionBlocker(templateId, null) != null;
    }

    private java.util.stream.Stream<MapDefinition> knownDefinitions() {
        var legacy = java.util.stream.Stream.of(maps.values(), drafts.values(), repairableMaps.values(), legacyMaps.values())
            .flatMap(Collection::stream);
        return pathSource == null ? legacy : java.util.stream.Stream.concat(legacy,
            java.util.stream.Stream.concat(pathSource.catalogue().stream(), pathSource.drafts().stream()));
    }

    public void reload() {
        MapStore.LoadedMaps loaded;
        try {
            loaded = managesDraftBackings ? store.loadOwnedDrafts() : store.loadAll();
        } catch (IOException exception) {
            throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, "", exception);
        }
        try {
            installLoaded(loaded);
        } catch (RuntimeException | Error failure) {
            loaded.draftBackings().values().forEach(CartographyReadLease::retire);
            throw failure;
        }
    }

    public MapRepository detachedCopy() { return new MapRepository(store, validation, pathSource, authoring, false); }

    public MapStore.LoadedMaps loadDetached() throws IOException { return store.loadOwnedDrafts(); }

    public void installLoaded(MapStore.LoadedMaps loaded) {
        if (pathSource != null) legacyInputIds(loaded).distinct().forEach(this::requireLegacyInput);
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
        installDraftBackings(loaded, null);
    }

    public void installScoped(MapStore.LoadedMaps loaded, String id) {
        if (pathSource != null && legacyInputIds(loaded).anyMatch(id::equals)) requireLegacyInput(id);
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
        installDraftBackings(loaded, id);
    }

    private void installDraftBackings(MapStore.LoadedMaps loaded, String scope) {
        retireDraftBackings(scope);
        loaded.draftBackings().forEach((definition, backing) -> {
            String id = definition.id();
            if ((scope == null || scope.equals(id)) && (drafts.get(id) == definition || repairableMaps.get(id) == definition)) {
                draftBackings.put(definition, backing);
            } else retireDraftBacking(backing);
        });
    }

    private void retireDraftBackings(String id) {
        draftBackings.entrySet().removeIf(entry -> {
            if (id != null && !id.equals(entry.getKey().id())) return false;
            retireDraftBacking(entry.getValue());
            return true;
        });
    }

    private void retireDraftBacking(CartographyReadLease backing) {
        draftReleases.removeIf(release -> release.isDone() && !release.isCompletedExceptionally());
        var release = backing.retire();
        if (!release.isDone() || release.isCompletedExceptionally()) draftReleases.add(release);
    }

    private void adoptDraftBacking(MapDefinition map) {
        var previous = drafts.get(map.id());
        if (previous == null) previous = repairableMaps.get(map.id());
        var backing = draftBackings.get(previous);
        if (backing == null) return;

        var retained = backing.retain(map.cartography());
        retireDraftBackings(map.id());
        draftBackings.put(map, retained);
    }

    public record PersistedDefinition(MapDefinition definition, boolean draft, java.util.UUID publicationOperation,
            PathSourceRepository.Revision publicationSource) {
        public PersistedDefinition(MapDefinition definition, boolean draft) { this(definition, draft, null, null); }
        public boolean sourcePublication() { return publicationOperation != null; }
    }
    public PersistedDefinition persistDefinition(MapDefinition map, boolean draft) throws IOException {
        requireDeletionIdentitiesAvailable(map.id(), map.worldTemplateId());
        if (draft && usesWritableSource(map.id())) {
            pathSource.persistDraft(map, pathSourceHead(map.id()).orElse(null),
                java.util.UUID.randomUUID(), LegacySourceReader.identity("draft-checkpoint-actor"));
            return new PersistedDefinition(map, true);
        }
        requireLegacySourceWrite(map.id());
        if (draft) store.saveDraft(map); else store.save(map);
        return new PersistedDefinition(map, draft);
    }

    public PersistedDefinition persistEditorDraft(MapDefinition map, PathSourceRepository.Revision expected,
            java.util.UUID operation, java.util.UUID actor,
            net.methanium.veiled.infrastructure.world.storage.IoCancellation cancellation,
            java.util.function.Consumer<MapSaveTransaction.NativeCheckpoint> journal) throws IOException {
        requireDeletionIdentitiesAvailable(map.id(), map.worldTemplateId());
        if (!usesWritableSource(map.id())) return persistDefinition(map, true);
        pathSource.persistDraft(map, expected, operation, actor, cancellation, journal);
        return new PersistedDefinition(map, true);
    }

    boolean draftCheckpointCommitted(String id, MapSaveTransaction.NativeCheckpoint checkpoint) {
        try {
            return requirePathSource().resolveDraftCheckpoint(id, checkpoint)
                .filter(outcome -> outcome.kind() == PathSourceRepository.OutcomeKind.APPLIED).isPresent();
        } catch (IOException failure) {
            throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, id, failure);
        }
    }

    void reconcileOrphanedDraftCheckpoints(java.util.Set<String> journalStages) {
        if (pathSource != null) pathSource.reconcileOrphanedDraftCheckpoints(journalStages);
    }

    void verifyCheckpointDraft(MapDefinition expected) {
        try (var opened = requirePathSource().openPersistedDraft(expected.id()).orElseThrow()) {
            var stored = opened.definition();
            if (stored.revision() < expected.revision() || stored.revision() == expected.revision() && !stored.equals(expected)) {
                throw new IllegalStateException("Persisted draft differs from its checkpoint receipt");
            }
        } catch (IOException failure) {
            throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, expected.id(), failure);
        }
    }

    public void installPersisted(PersistedDefinition receipt) {
        var map = receipt.definition();
        if (receipt.sourcePublication()) {
            requirePathSource().adoptPublication(map, receipt.publicationOperation(), receipt.publicationSource());
            publishedSnapshot = null;
            return;
        }
        if (receipt.draft() && usesSourceDraft(map.id())) {
            pathSource.adoptDraft(map);
            return;
        }
        requireLegacySourceWrite(map.id());
        adoptDraftBacking(map);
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
        if (pathSourceHead(id).isPresent()) {
            var expected = prepareRetirement(id);
            persistRetirement(expected);
            installRetirement(expected);
            return;
        }
        requireEditable(id);
        persistDelete(id, quarantineId);
        installDeleted(id);
    }

    public PathSourceStorage.Retirement prepareRetirement(String id) {
        if (!usesWritableSource(id) || pathSourceHead(id).isEmpty()) {
            throw new MapStorageException(MapStorageException.Kind.NOT_FOUND, id, null);
        }
        return pathSource.retirement(id);
    }

    public void persistRetirement(PathSourceStorage.Retirement expected) {
        try { requirePathSource().persistRetirement(expected); }
        catch (IOException failure) { throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, expected.name(), failure); }
    }

    public void installRetirement(PathSourceStorage.Retirement receipt) {
        requirePathSource().adoptRetirement(receipt);
        installDeleted(receipt.name());
    }

    public void persistDelete(String id, String quarantineId) {
        requireLegacySourceWrite(id);
        try {
            if (quarantineId == null) store.delete(id);
            else store.quarantineDelete(id, quarantineId);
        }
        catch (IOException failure) { throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, id, failure); }
    }

    public void installDeleted(String id) {
        retireDraftBackings(id);
        publishedSnapshot = null;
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

    boolean checkedDeletionMetadataExists(String id) throws IOException {
        return store.checkedDeletionMetadataExists(id);
    }

    boolean checkedDeletionQuarantineExists(String id, String quarantineId) throws IOException {
        return store.checkedDeletionQuarantineExists(id, quarantineId);
    }

    void confirmDeletionMove(String quarantineId) throws IOException {
        store.confirmDeletionMove(quarantineId);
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

    private void requireLegacySourceWrite(String mapId) {
        if (usesWritableSource(mapId) || pathSource != null && pathSource.activated() || usesSourceDraft(mapId)) {
            throw new MapStorageException(MapStorageException.Kind.STORAGE_FAILURE, mapId,
                new IllegalStateException("Map uses the selected path source generation"));
        }
    }

    private boolean usesSourceDraft(String id) {
        return pathSource != null && pathSource.owns(id);
    }

    private void requireLegacyInput(String id) {
        if (pathSource.activated() ? !pathSource.imported(id) : pathSource.owns(id)) {
            throw new IllegalStateException("Legacy map conflicts with the writable source generation: " + id);
        }
    }

    private static java.util.stream.Stream<String> legacyInputIds(MapStore.LoadedMaps loaded) {
        return java.util.stream.Stream.concat(
            java.util.stream.Stream.of(loaded.current(), loaded.legacy(), loaded.drafts())
                .flatMap(Collection::stream).map(MapDefinition::id),
            loaded.problems().stream().map(MapStore.MapLoadProblem::id));
    }

    private static MapStore.PersistedMapIdentity persistedIdentity(MapDefinition map, String filename) {
        return new MapStore.PersistedMapIdentity(map.id(), map.worldTemplateId(), map.revision(), map.artifactRevision(), filename);
    }

}
