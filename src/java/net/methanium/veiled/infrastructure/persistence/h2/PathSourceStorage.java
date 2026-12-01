package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.persistence.DraftCheckpointStaging;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.h2.SourceEdits.PreparedDraftCheckpoint;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.MapSaveTransaction.NativeCheckpoint;
import net.methanium.veiled.map.publication.PublicationRepository;

public final class PathSourceStorage {
    static final int MAX_SELECTION_BYTES = 32 * 1024 * 1024;
    record Selection(int version, String generation, String verificationSha256) {}
    public record Publication(MapDefinition definition, UUID operationId, Revision source, CartographyReadLease cartography) {}
    public record Retirement(String name, Revision draft, UUID publication, long metadataRevision) {}

    private final H2SourceDatabase database;
    private final Path operationRoot;
    private final DraftCheckpointStaging checkpointStaging;
    private final FileChannel ownerLock;
    private final Map<String, Revision> heads;
    private final Set<UUID> selectedMaps;
    private final Set<String> importedMaps;
    private final Set<String> retired = ConcurrentHashMap.newKeySet();
    private final boolean activated;
    private final Map<String, Publication> publications = new ConcurrentHashMap<>();
    private final java.util.List<CompletableFuture<Void>> retiredPublications = new java.util.ArrayList<>();
    private final NamedDraftCatalogue drafts = new NamedDraftCatalogue();
    private final WorldIoExecutor writes;
    private CompletableFuture<Void> shutdown;

    private PathSourceStorage(H2SourceDatabase database, FileChannel ownerLock, Map<String, Revision> heads, Path operationRoot,
            boolean activated, int queuedWrites) throws IOException, SQLException {
        this.database = database;
        this.operationRoot = operationRoot;
        checkpointStaging = new DraftCheckpointStaging(operationRoot.resolveSibling("draft-checkpoints"));
        this.ownerLock = ownerLock;
        this.heads = new ConcurrentHashMap<>(heads);
        importedMaps = Set.copyOf(heads.keySet());
        this.activated = activated;
        var loadedDrafts = NamedMapDrafts.entries(database);
        try {
            for (var entry : loadedDrafts) {
                if (!MapIds.valid(entry.name())) throw new IOException("Invalid named source map");
                var previous = this.heads.putIfAbsent(entry.name(), entry.head());
                if (previous != null && !previous.equals(entry.head())) throw new IOException("Conflicting named source map");
                if (entry.openedDraft() != null) drafts.put(entry.openedDraft());
            }
            selectedMaps = ConcurrentHashMap.newKeySet();
            for (var head : this.heads.values()) {
                if (!selectedMaps.add(head.mapId())) throw new IOException("Source map has more than one name");
            }
            publications.putAll(loadPublications(database.publications(), this.heads));
            for (var retirement : MapRetirements.entries(database)) adoptRetirement(retirement);
            writes = new WorldIoExecutor("Veiled-Source-Edits", queuedWrites);
        } catch (IOException | SQLException | RuntimeException | Error failure) {
            releasePublications(publications);
            for (var entry : loadedDrafts) {
                if (entry.openedDraft() != null) entry.openedDraft().close();
            }
            throw failure;
        }
    }

    public static PathSourceStorage open(Path directory, int connections, int queuedWrites) throws IOException, SQLException {
        if (queuedWrites < 1) throw new IllegalArgumentException("Source write queue must admit at least one edit");
        DurableFiles.createDirectories(directory);
        Path root = directory.toRealPath();
        var ownerLock = SourceGenerationActivation.lock(root.resolve(".owner-lock"));
        try {
            return openLocked(root, ownerLock, connections, queuedWrites);
        } catch (IOException | SQLException | RuntimeException failure) {
            try { ownerLock.close(); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private static PathSourceStorage openLocked(Path root, FileChannel ownerLock, int connections, int queuedWrites)
            throws IOException, SQLException {
        NativeMigrationPreparation.requireSettled(root);
        Path selection = root.resolve("selected.json");
        if (Files.notExists(selection, LinkOption.NOFOLLOW_LINKS)) {
            if (SourceGenerationActivation.hasActivationRecord(root)) {
                throw new IOException("Path source activation needs reconciliation. Rerun activatePathSource offline.");
            }
            Path defaultDatabase = root.resolve("database");
            H2SourceDatabase owner;
            if (Files.notExists(defaultDatabase, LinkOption.NOFOLLOW_LINKS)) {
                DurableFiles.createDirectories(defaultDatabase);
                owner = H2SourceDatabase.create(defaultDatabase, connections);
            } else {
                if (!Files.isDirectory(defaultDatabase, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid default database");
                owner = H2SourceDatabase.openSelected(defaultDatabase, connections, null);
            }
            try {
                return new PathSourceStorage(owner, ownerLock, Map.of(), root.resolve("fork-operations"), false, queuedWrites);
            } catch (IOException | SQLException | RuntimeException failure) {
                closeAfterFailure(owner, failure);
                throw failure;
            }
        }

        if (!Files.isRegularFile(selection, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid path source selection");
        var selected = StrictJson.decode(StrictJson.read(selection, MAX_SELECTION_BYTES), Selection.class);
        Path staged = SourceGenerationActivation.generation(root, selected.generation());
        NativeGenerationMigration.Committed migration = null;
        Selection legacy = null;
        switch (selected.version()) {
            case 2 -> legacy = selected;
            case NativeGenerationMigration.SELECTOR_VERSION -> {
                migration = NativeGenerationMigration.committed(root, selected);
                legacy = NativeGenerationMigration.legacyPredecessor(migration);
            }
            default -> throw new IOException("Unsupported path source selection. Activate a verified generation offline.");
        }
        Path legacyRoot = null;
        SourceGenerationActivation.CapturedGeneration captured;
        if (legacy != null) {
            legacyRoot = SourceGenerationActivation.generation(root, legacy.generation());
            SourceGenerationActivation.requireCommitted(root, legacyRoot, legacy);
            captured = SourceGenerationActivation.verifiedGeneration(legacyRoot, legacy);
        } else {
            captured = new SourceGenerationActivation.CapturedGeneration(migration.receipt().engine(), Map.of());
        }
        if (migration != null && !migration.intent().predecessor().importedMaps().equals(captured.heads().keySet()))
            throw new IOException("Selected database provenance differs");

        if (!Files.isDirectory(staged.resolve("database"), LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing selected database");
        var nativeIdentity = migration == null ? null : new NativeGenerationSchema.Identity(
            migration.receipt().operation(), migration.receipt().intentSha256());
        var owner = H2SourceDatabase.openSelected(staged.resolve("database"), connections, nativeIdentity);
        try {
            if (!captured.engine().equals(StagedPathSourceImport.databaseIdentity(owner))) {
                throw new IOException("Selected database does not match the verified engine and schema");
            }
            var current = SourceGenerationActivation.currentImportedHeads(owner, captured);
            var storage = new PathSourceStorage(owner, ownerLock, current, root.resolve("fork-operations"), legacy != null, queuedWrites);
            if (legacyRoot != null) SourceGenerationActivation.requirePublications(legacyRoot, owner, current, storage.publications);
            return storage;
        } catch (IOException | SQLException | RuntimeException failure) {
            closeAfterFailure(owner, failure);
            throw failure;
        }
    }

    static void verifyMigrationPredecessor(Path root, Selection legacy, H2SourceDatabase target, Set<String> imported)
            throws IOException, SQLException {
        Path generation = SourceGenerationActivation.generation(root, legacy.generation());
        SourceGenerationActivation.requireCommitted(root, generation, legacy);
        var captured = SourceGenerationActivation.verifiedGeneration(generation, legacy);
        if (!imported.equals(captured.heads().keySet())) throw new IOException("Native predecessor import inventory differs");
        var heads = SourceGenerationActivation.currentImportedHeads(target, captured);
        var temporary = loadPublications(target.publications(), heads);
        try {
            SourceGenerationActivation.requirePublications(generation, target, heads, temporary);
        } finally {
            releasePublications(temporary);
        }
    }

    public Optional<Revision> head(String mapId) {
        return retired(mapId) ? Optional.empty() : Optional.ofNullable(heads.get(mapId));
    }

    public boolean owns(String mapId) { return mapId != null && heads.containsKey(mapId); }

    public boolean retired(String mapId) { return mapId != null && retired.contains(mapId); }

    public boolean retiredTemplate(String templateId, String except) {
        for (var name : retired) {
            if (name.equals(except)) continue;
            var draft = drafts.get(name);
            var published = publications.get(name);
            if (draft != null && java.util.Objects.equals(templateId, draft.worldTemplateId())
                    || published != null && java.util.Objects.equals(templateId, published.definition().worldTemplateId())) return true;
        }
        return false;
    }

    public Retirement retirement(String name) {
        var draft = heads.get(name);
        if (draft == null) throw new RepositoryFailure("Unknown source map " + name);
        var published = publications.get(name);
        var metadata = drafts.get(name);
        return new Retirement(name, draft, published == null ? null : published.operationId(),
            metadata == null ? 0 : metadata.revision());
    }

    public void persistRetirement(Retirement expected) throws IOException {
        var head = heads.get(expected.name());
        if (head == null || !head.mapId().equals(expected.draft().mapId())) {
            throw new IOException("Unknown source map for retirement: " + expected.name());
        }
        try {
            MapRetirements.commit(database, expected);
        } catch (SQLException failure) {
            throw new IOException("Could not retire source map " + expected.name(), failure);
        }
    }

    public synchronized void adoptRetirement(Retirement receipt) {
        if (!receipt.equals(retirement(receipt.name()))) throw new RepositoryFailure("Map retirement heads differ: " + receipt.name());
        retired.add(receipt.name());
        drafts.retire(receipt.name());
    }

    public boolean activated() { return activated; }

    public boolean imported(String mapId) { return importedMaps.contains(mapId); }

    public Optional<MapDefinition> draft(String mapId) {
        return retired(mapId) ? Optional.empty() : Optional.ofNullable(drafts.get(mapId));
    }

    public Collection<MapDefinition> drafts() {
        return drafts.values().stream().filter(draft -> !retired(draft.id())).toList();
    }

    public record ForkRequest(UUID operation, UUID workspace, UUID actor, String target, UUID publication, Revision source) {}
    public record ForkReceipt(ForkRequest request, Revision target, MapDefinition definition,
            CartographyReadLease cartography) implements AutoCloseable {
        @Override public void close() { cartography.retire(); }
    }

    public boolean reserveFork(ForkRequest request) throws IOException {
        MapIds.require(request.target());
        DurableFiles.createDirectories(operationRoot);
        Path receipt = operationRoot.resolve(request.target() + ".json");
        if (Files.exists(receipt)) {
            var recorded = StrictJson.decode(StrictJson.read(receipt, MAX_SELECTION_BYTES), ForkRequest.class);
            if (!request.equals(recorded)) throw new IOException("Fork operation identity is already in use");
            return true;
        } else {
            DurableFiles.writeUtf8(receipt, StrictJson.GSON.toJson(request) + "\n");
            return false;
        }
    }

    public ForkReceipt persistFork(ForkRequest request, net.methanium.veiled.infrastructure.world.PublishedMatchSource selected,
            net.methanium.veiled.infrastructure.world.storage.IoCancellation cancellation) throws IOException {
        if (!request.publication().equals(selected.publicationId()) || !request.source().mapId().equals(selected.sourceMap())) {
            throw new IOException("Fork selected source differs from its reservation");
        }
        reserveFork(request);
        try (var publication = selected.repository().leasePublication(request.publication())) {
            if (!publication.checked().manifest().intent().source().equals(request.source())) {
                throw new IOException("Fork selected publication source revision differs");
            }
            try (var source = pin(request.source())) {
                var definition = net.methanium.veiled.map.persistence.CanonicalForkMetadata.create(
                    request.target(), selected.definition(), source, cancellation);
                var existing = NamedMapDrafts.entry(database, request.target());
                if (existing != null) {
                    var opened = existing.openedDraft();
                    if (!existing.head().mapId().equals(request.operation()) || opened == null) {
                        if (opened != null) opened.close();
                        throw new IOException("Fork target belongs to another operation or has no draft");
                    }
                    return new ForkReceipt(request, existing.head(), opened.definition(), opened.cartography());
                }
                var head = CanonicalSourceFork.copy(database, source, request.operation(), request.actor(), cancellation);
                cancellation.check();
                database.read(connection -> H2Transactions.write(connection, tx -> {
                    NamedMapDrafts.register(tx, request.target(), request.operation());
                    NamedMapDrafts.checkpoint(tx, request.operation(), definition, null);
                    return null;
                }));
                return new ForkReceipt(request, head, definition, CartographyReadLease.retainDocument(definition.cartography()));
            }
        } catch (SQLException failure) {
            throw new IOException("Could not commit canonical source fork", failure);
        }
    }

    public synchronized void adoptFork(ForkReceipt receipt) throws IOException {
        if (!receipt.target().mapId().equals(receipt.request().operation()) || receipt.definition() == null
                || !receipt.definition().id().equals(receipt.request().target())) {
            throw new IOException("Fork receipt no longer owns its target");
        }
        var existing = heads.get(receipt.request().target());
        if (existing != null && !existing.equals(receipt.target())) throw new IOException("Fork target source head changed before adoption");
        adoptSource(receipt.request().target(), receipt.target());
        adoptDraft(receipt.definition(), receipt.cartography());
    }

    public Revision ensureSource(MapDefinition definition) throws IOException {
        if (retired(definition.id())) throw new IOException("Map is retired: " + definition.id());
        var existing = heads.get(definition.id());
        if (existing != null) return existing;
        try {
            return adoptSource(definition.id(), NamedMapDrafts.create(database, definition, false));
        } catch (SQLException failure) {
            throw new IOException("Could not create source map " + definition.id(), failure);
        }
    }

    public void persistDraft(MapDefinition draft, Revision expected, UUID operation, UUID actor) throws IOException {
        persistDraft(draft, expected, operation, actor, new IoCancellation(), ignored -> {});
    }

    public void persistDraft(MapDefinition draft, Revision expected, UUID operation, UUID actor, IoCancellation cancellation,
            java.util.function.Consumer<NativeCheckpoint> journal) throws IOException {
        try {
            cancellation.check();
            var current = heads.get(draft.id());
            if (current == null && expected == null) {
                adoptSource(draft.id(), NamedMapDrafts.create(database, draft, true));
                return;
            }
            if (current == null || expected == null || !expected.mapId().equals(current.mapId())) {
                throw new IOException("Source map changed before the draft checkpoint: " + draft.id());
            }

            var result = checkpoint(draft, expected, operation, actor, cancellation, journal);
            adoptHead(draft.id(), result);
            if (result.kind() == OutcomeKind.HEAD_CONFLICT) throw new HeadConflict(expected, result.observed());
            if (result.kind() != OutcomeKind.APPLIED) throw new IOException("Invalid destination edit for " + draft.id());
        } catch (SQLException | RepositoryFailure failure) {
            throw new IOException("Could not persist source draft " + draft.id(), failure);
        }
    }

    private Outcome checkpoint(MapDefinition draft, Revision expected, UUID operation, UUID actor, IoCancellation cancellation,
            java.util.function.Consumer<NativeCheckpoint> journal) throws SQLException, IOException {
        Path directory = checkpointStaging.begin(draft.id(), expected, operation);
        NativeCheckpoint evidence = null;
        boolean recoveryPinned = false;
        boolean unresolved = false;
        Throwable failed = null;
        try (var retained = drafts.retainCurrent(draft.id()); var source = pin(expected);
                var prepared = PreparedDraftCheckpoint.prepare(database, directory, draft,
                    retained == null ? null : retained.definition(), source, operation, actor, cancellation)) {
            evidence = prepared.evidence();
            checkpointStaging.seal(directory, evidence);
            journal.accept(evidence);
            recoveryPinned = true;
            database.repository().retain(expected, H2PathSourceRepository.RetentionKind.RECOVERY, operation);

            var connection = database.acquire(false);
            H2Transactions.Settlement<Outcome> settlement;
            try {
                settlement = H2Transactions.settle(connection, prepared::write);
            } catch (Error failure) {
                unresolved = true;
                try {
                    connection.close();
                } catch (SQLException | RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            } finally {
                database.release(false);
            }
            if (settlement.uncertainty() == null) {
                settlement.cleanupFailure().ifPresent(cleanup -> Veiled.LOGGER.warn(
                    "Draft checkpoint transaction for {} committed with connection cleanup failure", draft.id(), cleanup));
                return settlement.outcome();
            }

            Outcome recovered;
            unresolved = true;
            try {
                recovered = readCheckpoint(evidence);
            } catch (SQLException | RepositoryFailure lookupFailure) {
                settlement.uncertainty().addSuppressed(lookupFailure);
                throw new IOException("Draft checkpoint outcome is unresolved for " + draft.id(), settlement.uncertainty());
            }
            unresolved = false;
            if (recovered == null) throw new IOException("Draft checkpoint did not commit for " + draft.id(), settlement.uncertainty());
            return recovered;
        } catch (SQLException | IOException | RuntimeException | Error failure) {
            failed = failure;
            throw failure;
        } finally {
            if (unresolved) {
                checkpointStaging.finished(directory);
            } else {
                try {
                    if (recoveryPinned) retireDraftCheckpoint(draft.id(), evidence);
                    else checkpointStaging.remove(directory);
                } catch (SQLException | IOException | RuntimeException cleanup) {
                    if (failed == null) throw cleanup;
                    failed.addSuppressed(cleanup);
                } finally {
                    checkpointStaging.finished(directory);
                }
            }
        }
    }

    private Outcome readCheckpoint(NativeCheckpoint evidence) throws SQLException {
        var connection = database.acquire(true);
        try (connection) {
            connection.setAutoCommit(false);
            SourceEdits.lock(connection, evidence.expected().mapId());
            return SourceEdits.Receipts.replay(connection, PreparedDraftCheckpoint.key(evidence));
        } finally {
            database.release(true);
        }
    }

    public Optional<Outcome> resolveDraftCheckpoint(String name, NativeCheckpoint evidence) throws IOException {
        var selected = heads.get(name);
        if (selected == null || !selected.mapId().equals(evidence.expected().mapId())) {
            throw new IOException("Draft checkpoint belongs to a different source map: " + name);
        }
        try {
            var outcome = readCheckpoint(evidence);
            if (outcome != null) adoptHead(name, outcome);
            retireDraftCheckpoint(name, evidence);
            return Optional.ofNullable(outcome);
        } catch (SQLException | RepositoryFailure failure) {
            throw new IOException("Could not establish draft checkpoint outcome for " + name, failure);
        }
    }

    private void retireDraftCheckpoint(String name, NativeCheckpoint evidence) throws SQLException, IOException {
        checkpointStaging.requireOwner(name, evidence);
        database.repository().release(evidence.expected().mapId(), H2PathSourceRepository.RetentionKind.RECOVERY, evidence.operation());
        checkpointStaging.remove(evidence);
    }

    public void reconcileOrphanedDraftCheckpoints(Set<String> journalStages) {
        checkpointStaging.reconcileOrphans(journalStages, (name, expected) -> {
            var selected = heads.get(name);
            return selected != null && selected.mapId().equals(expected.mapId());
        }, this::resolveDraftCheckpoint);
    }

    public record PersistedDraft(MapDefinition definition, CartographyReadLease cartography) implements AutoCloseable {
        @Override public void close() { cartography.retire(); }
    }

    public Optional<PersistedDraft> openPersistedDraft(String mapId) throws IOException {
        try {
            var entry = NamedMapDrafts.entry(database, mapId);
            if (entry == null || entry.openedDraft() == null) return Optional.empty();
            var opened = entry.openedDraft();
            try {
                adoptSource(mapId, entry.head());
                return Optional.of(new PersistedDraft(opened.definition(), opened.cartography()));
            } catch (RuntimeException | Error failure) {
                opened.close();
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IOException("Could not read source draft " + mapId, failure);
        }
    }

    private Revision adoptSource(String name, Revision revision) {
        selectedMaps.add(revision.mapId());
        return heads.merge(name, revision, (old, updated) -> {
            if (!old.mapId().equals(updated.mapId())) throw new RepositoryFailure("Conflicting source map " + name);
            return old.ordinal() >= updated.ordinal() ? old : updated;
        });
    }

    public synchronized void adoptDraft(MapDefinition draft) {
        adoptDraft(draft, null);
    }

    private void adoptDraft(MapDefinition draft, CartographyReadLease owner) {
        if (retired(draft.id())) throw new RepositoryFailure("Map is retired: " + draft.id());
        drafts.adopt(draft, owner);
    }

    public CartographyReadLease retainDraftCartography(MapDefinition draft) {
        return drafts.retain(draft);
    }

    public Optional<MapDefinition> publication(String mapId) { return published(mapId).map(Publication::definition); }

    public Optional<MapDefinition> persistedPublication(String mapId) {
        return Optional.ofNullable(publications.get(mapId)).map(Publication::definition);
    }

    public Optional<Publication> published(String mapId) {
        return retired(mapId) ? Optional.empty() : Optional.ofNullable(publications.get(mapId));
    }

    public Collection<MapDefinition> catalogue() {
        return publications.values().stream().map(Publication::definition).filter(map -> !retired(map.id()))
            .sorted(Comparator.comparing(MapDefinition::id)).toList();
    }

    public synchronized void adoptPublication(MapDefinition definition, UUID operationId, Revision source) {
        if (head(definition.id()).filter(current -> current.mapId().equals(source.mapId())).isEmpty()) {
            throw new RepositoryFailure("Publication belongs to an unselected map");
        }
        var current = publications.get(definition.id());
        if (current == null || current.definition().revision() < definition.revision()) {
            var backing = CartographyReadLease.retainDocument(definition.cartography());
            publications.put(definition.id(), new Publication(definition, operationId, source, backing));
            if (current != null) {
                retiredPublications.removeIf(receipt -> receipt.isDone() && !receipt.isCompletedExceptionally());
                retiredPublications.add(current.cartography().retire());
            }
        } else if (current.definition().revision() == definition.revision()
                && (!current.operationId().equals(operationId) || !current.source().equals(source)
                    || !current.definition().equals(definition))) {
            throw new RepositoryFailure("Conflicting publication adoption for " + definition.id());
        }
    }

    static Map<String, Publication> loadPublications(H2PublicationRepository repository, Map<String, Revision> sources)
            throws IOException, SQLException {
        var result = new HashMap<String, Publication>();
        try {
            // Activated generations must still verify the retained publication after retirement.
            for (var entry : sources.entrySet()) {
                String mapId = entry.getKey();
                var head = repository.retainedHead(entry.getValue().mapId());
                if (head.isPresent()) {
                    var checked = head.orElseThrow();
                    var intent = checked.manifest().intent();
                    var opened = MapDefinitionPublication.open(repository, checked, mapId);
                    result.put(mapId, new Publication(opened.definition(), intent.id(), intent.source(), opened.cartography()));
                }
            }
            return result;
        } catch (IOException | SQLException | RuntimeException | Error failure) {
            releasePublications(result);
            throw failure;
        }
    }

    static CompletableFuture<Void> releasePublications(Map<String, Publication> owned) {
        return CompletableFuture.allOf(owned.values().stream().map(publication -> publication.cartography().retire())
            .toArray(CompletableFuture[]::new));
    }

    private synchronized CompletableFuture<Void> retirePublications() {
        retiredPublications.add(releasePublications(publications));
        publications.clear();
        return CompletableFuture.allOf(retiredPublications.toArray(CompletableFuture[]::new));
    }

    public View pin(Revision revision) {
        requireSelected(revision);
        return database.repository().pin(revision);
    }

    public View current(Revision revision) {
        requireSelected(revision);
        return database.repository().current(revision);
    }

    private void requireSelected(Revision revision) {
        if (!selectedMaps.contains(revision.mapId())) {
            throw new RepositoryFailure("Source revision belongs to an unselected map");
        }
    }

    public PublicationRepository publications() { return database.publications(); }

    public H2PhotographRepository photographs() { return database.publications().photographs(); }

    public WorldIoExecutor.Submission<Attempt> edit(String map, Operation edit, int maxChanges) {
        return writes.submit(() -> {
            requireMap(map, edit);
            var result = database.repository().edit(edit, maxChanges);
            if (result instanceof Uncertain uncertain) {
                try {
                    result = database.repository().outcome(edit)
                        .<Attempt>map(outcome -> new Confirmed(outcome, Optional.of(uncertain.failure()))).orElse(uncertain);
                } catch (RepositoryFailure lookupFailure) {
                    uncertain.failure().addSuppressed(lookupFailure);
                }
            }
            if (result instanceof Confirmed confirmed) adoptHead(map, confirmed.outcome());
            return result;
        });
    }

    public WorldIoExecutor.Submission<Optional<Outcome>> outcome(String map, Operation edit) {
        return writes.submit(() -> {
            requireMap(map, edit);
            var outcome = database.repository().outcome(edit);
            outcome.ifPresent(receipt -> adoptHead(map, receipt));
            return outcome;
        });
    }

    private void requireMap(String map, Operation edit) {
        var selected = heads.get(map);
        if (selected == null || !selected.mapId().equals(edit.expected().mapId())) {
            throw new RepositoryFailure("Edit belongs to an unselected source map");
        }
    }

    private void adoptHead(String map, Outcome outcome) {
        Revision observed = outcome.committed().orElse(outcome.observed());
        heads.computeIfPresent(map, (key, current) -> observed.ordinal() > current.ordinal() ? observed : current);
    }

    public synchronized WorldIoExecutor.Submission<SourceRetentionService.Report> observeRetention() {
        return writes.submit(database.retention()::observe);
    }

    public synchronized CompletableFuture<Void> close() {
        if (shutdown == null) {
            database.retention().stopAdmission();
            shutdown = writes.drain().thenCompose(ignored -> CompletableFuture.allOf(drafts.retireAll(), retirePublications()))
                .thenRunAsync(() -> {
                    try (ownerLock) {
                        database.close();
                    } catch (IOException | SQLException failure) {
                        throw new CompletionException(failure);
                    }
                }, Thread::startVirtualThread);
        }
        return shutdown.copy();
    }

    private static void closeAfterFailure(H2SourceDatabase owner, Throwable failure) {
        try {
            owner.close();
        } catch (IOException | SQLException cleanup) {
            failure.addSuppressed(cleanup);
        }
    }
}
