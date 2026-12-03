package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.MAX_SELECTION_BYTES;
import static net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.Selection;
import static net.methanium.veiled.infrastructure.persistence.h2.StagedPathSourceImport.*;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.persistence.LegacyMapPublication;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapDeletionTransactionStore;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Manifest;

public final class SourceGenerationActivation {
    private static final String ACTIVATION = "activation.json";
    private static final String SELECTED = "selected.json";
    private static final UUID MIGRATION_ACTOR = LegacySourceReader.identity("activation-actor");

    private record Receipt(String kind, String bindingSha256) {}
    private record Release(String mapId, UUID operation, List<Receipt> receipts) {}
    private record Draft(String mapId, long metadataRevision, Revision source) {}
    private record Activation(Selection selector, List<Release> releases, List<Draft> drafts) {}
    private record MapInputs(Imported published, Imported draft) {
        Imported primary() { return published == null ? draft : published; }

        boolean hasActiveDraft() {
            return draft != null && (published == null || published.input().revision() < draft.input().revision());
        }
    }

    private SourceGenerationActivation() {}

    public static void main(String[] args) throws IOException, SQLException {
        if (args.length != 5) {
            throw new IllegalArgumentException("Usage: activatePathSource <stopped-server-maps-directory> <path-source-root> "
                + "<generation-name> <world-storage-root> <map-transaction-directory>");
        }
        System.out.println(activate(Path.of(args[0]), Path.of(args[1]), args[2], Path.of(args[3]), Path.of(args[4])));
    }

    static Path activate(Path legacyDirectory, Path directory, String name, Path worlds, Path transactions)
            throws IOException, SQLException {
        Path root = directory.toRealPath();
        Path legacy = legacyDirectory.toRealPath();
        if (legacy.startsWith(root) || root.startsWith(legacy)) throw new IOException("Legacy and H2 stores must be separate");

        try (var owner = lock(root.resolve(".owner-lock"))) {
            Path staged = generation(root, name);
            try (var importer = lock(staged.resolve(".import-lock"))) {
                return activateLocked(root, staged, name, legacy, worlds, transactions);
            }
        }
    }

    private static Path activateLocked(Path root, Path staged, String name, Path legacy, Path worlds, Path transactions)
            throws IOException, SQLException {
        NativeMigrationPreparation.requireSettled(root);
        Path selected = root.resolve(SELECTED);
        if (!Files.notExists(selected, LinkOption.NOFOLLOW_LINKS)) {
            var existing = read(selected, Selection.class);
            if (existing.version() != 2 || !name.equals(existing.generation())) {
                throw new IOException("This storage already selects another generation");
            }
            requireCommitted(root, staged, existing);
            DurableFiles.forceDirectory(root);
            return selected;
        }

        requireEmptyDefault(root.resolve("database"));
        var deletions = new MapDeletionTransactionStore(transactions.resolve("deletions")).load();
        if (!new MapSaveTransactionStore(transactions).loadAll().isEmpty()
                || !deletions.transactions().isEmpty() || !deletions.problems().isEmpty()) {
            throw new IOException("Settle legacy saves and deletions before activating a generation");
        }
        Path manifest = staged.resolve("inputs.json");
        Path report = staged.resolve("verification.json");
        var inputs = capture(legacy);
        requireManifest(manifest, inputs);
        var verified = readResolvedVerification(report);
        if (!PackageHashes.sha256(manifest).equals(verified.manifestSha256())
                || !verified.sources().stream().map(Imported::input).toList().equals(inputs)
                || inputs.isEmpty()) {
            throw new IOException("The verification report does not match a nonempty staged input manifest");
        }
        var selector = new Selection(2, name, PackageHashes.sha256(report));
        Path activation = root.resolve(ACTIVATION);
        requireMatchingIntent(activation, selector);
        requireMatchingIntent(staged.resolve(ACTIVATION), selector);

        var maps = new LinkedHashMap<String, MapInputs>();
        for (var input : verified.sources()) {
            try (var reader = openInput(legacy, input.input())) {
                if (!reader.unresolvedBindings().isEmpty()) throw unresolved(input.input());
            }
            if (!input.stagedHead().mapId().equals(input.input().sourceMapId())) {
                throw new IOException("Verification names a different source map");
            }
            maps.compute(input.input().mapId(), (key, previous) -> input.input().filename().equals("map.json")
                ? new MapInputs(input, previous == null ? null : previous.draft())
                : new MapInputs(previous == null ? null : previous.published(), input));
        }

        Path database = staged.resolve("database");
        if (!Files.isDirectory(database, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing staged database");
        var releases = new java.util.ArrayList<Release>();
        var drafts = new LinkedHashMap<String, Draft>();
        try (var opened = H2SourceDatabase.open(database, 1)) {
            requireStagedSources(opened, legacy, verified, maps);
            for (var entry : maps.entrySet()) {
                var sources = entry.getValue();
                if (sources.published() != null) {
                    var input = sources.published().input();
                    Path metadata = legacy.resolve(input.mapId()).resolve(input.filename());
                    UUID operation = LegacySourceReader.identity("activation/" + input.mapId() + "/" + input.sha256());
                    LegacyMapPublication.install(opened.publications(), sources.published().stagedHead(),
                        metadata, worlds, staged, operation, MIGRATION_ACTOR);
                    var publication = opened.publications().manifest(operation).orElseThrow();
                    releases.add(release(entry.getKey(), publication.manifest()));
                }
                if (sources.hasActiveDraft()) {
                    var revision = LegacyDraftReconciliation.install(opened, legacy, worlds,
                        sources.published(), sources.draft(), MIGRATION_ACTOR);
                    drafts.put(entry.getKey(), new Draft(entry.getKey(), sources.draft().input().revision(), revision));
                }
            }
        }

        var commit = new Activation(selector, List.copyOf(releases), List.copyOf(drafts.values()));
        var heads = new LinkedHashMap<String, Revision>();
        maps.forEach((id, source) -> heads.put(id, drafts.containsKey(id) ? drafts.get(id).source() : source.primary().stagedHead()));
        try (var reopened = H2SourceDatabase.open(database, 1)) {
            requireStagedSources(reopened, legacy, verified, maps);
            var publications = SourceMapCatalogue.loadPublicationMetadata(reopened.publications(), heads);
            requirePublications(commit, reopened, heads, publications, true);
            SourceMapCatalogue.releasePublications(SourceMapCatalogue.loadPublications(reopened.publications(), heads));
        }

        DurableFiles.forceTree(database);
        if (!inputs.equals(capture(legacy))) throw new IOException("Legacy maps changed during activation");
        String document = StrictJson.GSON.toJson(commit);
        installRecord(staged.resolve(ACTIVATION), commit, document);
        installRecord(activation, commit, document);
        writeAtomic(selected, StrictJson.GSON.toJson(selector));
        return selected;
    }

    private static void requireStagedSources(H2SourceDatabase owner, Path legacy, Verification verified, Map<String, MapInputs> inputs)
            throws IOException, SQLException {
        if (!verified.engine().equals(databaseIdentity(owner))) throw new IOException("Staged engine or schema differs");
        long count = owner.read(connection -> Jdbc.one(connection, "SELECT COUNT(*) FROM map_catalog", row -> row.getLong(1)));
        if (count != verified.sources().size()) throw new IOException("Unexpected sources in the staged catalog");
        for (var source : verified.sources()) {
            try (var reader = openInput(legacy, source.input())) {
                var map = inputs.get(source.input().mapId());
                try (var opened = source == map.primary() && map.hasActiveDraft()
                        ? NamedMapDrafts.openPersistedDraft(owner, source.input().mapId()) : null) {
                    if (opened != null) {
                        var draft = opened.definition();
                        if (!draft.equals(LegacyDraftReconciliation.definition(legacy, map.draft()))) {
                            throw new IOException("Staged draft differs from its captured metadata " + source.input().mapId());
                        }
                        PathSourceImportVerification.verifyPinned(owner.repository(), source.stagedHead(), reader);
                        LegacyDraftReconciliation.requireDraftHead(owner, source.stagedHead(), draft);
                    } else {
                        PathSourceImportVerification.verify(owner.repository(), source.stagedHead(), reader);
                    }
                }
            }
        }
    }

    static void requireCommitted(Path root, Path staged, Selection selector) throws IOException {
        var intent = read(root.resolve(ACTIVATION), Activation.class);
        var verified = read(staged.resolve(ACTIVATION), Activation.class);
        if (!intent.equals(verified) || !selector.equals(intent.selector())) {
            throw new IOException("The selector and activation records disagree");
        }
    }

    record CapturedGeneration(StagedPathSourceImport.Engine engine, Map<String, Revision> heads) {}

    record SelectedProvenance(CapturedGeneration captured, Engine expectedEngine,
            NativeGenerationSchema.Identity nativeIdentity, Path legacyRoot) {
        Map<String, Revision> verify(H2SourceDatabase owner) throws IOException, SQLException {
            if (!expectedEngine.equals(StagedPathSourceImport.databaseIdentity(owner))
                    || !Objects.equals(nativeIdentity, owner.nativeGeneration())) {
                throw new IOException("Selected database does not match the verified engine, schema and generation");
            }
            return currentImportedHeads(owner, captured);
        }

        void verifyActivation(H2SourceDatabase owner, Map<String, Revision> current) throws IOException, SQLException {
            if (legacyRoot != null) {
                var retained = SourceMapCatalogue.loadPublicationMetadata(owner.publications(), current);
                requirePublications(legacyRoot, owner, current, retained, false);
            }
        }
    }

    static SelectedProvenance selectedProvenance(Path root, Selection selected) throws IOException {
        var schemaMigrations = new ArrayList<SourceSchemaMigration.Receipt>();
        var physical = selected;
        while (physical != null && SourceSchemaMigration.isSchemaSelector(physical)) {
            var receipt = SourceSchemaMigration.receipt(root, physical);
            schemaMigrations.addFirst(receipt);
            physical = receipt.predecessor();
        }
        NativeGenerationMigration.Committed migration = null;
        Selection legacy = null;
        if (physical != null) {
            switch (physical.version()) {
                case 2 -> legacy = physical;
                case NativeGenerationMigration.SELECTOR_VERSION -> {
                    migration = NativeGenerationMigration.committed(root, physical);
                    legacy = NativeGenerationMigration.legacyPredecessor(migration);
                }
                default -> throw new IOException("Unsupported path source selection. Activate a verified generation offline.");
            }
        }
        Path legacyRoot = null;
        CapturedGeneration captured;
        if (legacy != null) {
            legacyRoot = generation(root, legacy.generation());
            requireCommitted(root, legacyRoot, legacy);
            captured = verifiedGeneration(legacyRoot, legacy);
        } else {
            var engine = migration == null ? schemaMigrations.getFirst().source() : migration.receipt().engine();
            captured = new CapturedGeneration(engine, Map.of());
        }
        if (migration != null && !migration.intent().predecessor().importedMaps().equals(captured.heads().keySet()))
            throw new IOException("Selected database provenance differs");

        var nativeIdentity = migration == null ? null : new NativeGenerationSchema.Identity(
            migration.receipt().operation(), migration.receipt().intentSha256());
        var expectedEngine = captured.engine();
        for (var schemaMigration : schemaMigrations) {
            if (!Objects.equals(nativeIdentity, schemaMigration.nativeIdentity()) || !expectedEngine.equals(schemaMigration.source())) {
                throw new IOException("Source schema migration predecessor differs");
            }
            expectedEngine = schemaMigration.target();
        }
        return new SelectedProvenance(captured, expectedEngine, nativeIdentity, legacyRoot);
    }

    static Map<String, Revision> currentImportedHeads(H2SourceDatabase owner, CapturedGeneration captured) throws IOException {
        var current = new HashMap<String, Revision>();
        for (var entry : captured.heads().entrySet()) {
            var head = owner.repository().draftHead(entry.getValue().mapId());
            if (head.ordinal() < entry.getValue().ordinal()) throw new IOException("Path source head predates verification");
            current.put(entry.getKey(), head);
        }
        return current;
    }

    static CapturedGeneration verifiedGeneration(Path generation, Selection selected) throws IOException {
        Path report = generation.resolve("verification.json");
        if (!Files.isRegularFile(report, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(generation.resolve("inputs.json"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Missing selected generation verification files");
        }
        var verified = StagedPathSourceImport.readResolvedVerification(report);
        if (!PackageHashes.sha256(report).equals(selected.verificationSha256())
                || !PackageHashes.sha256(generation.resolve("inputs.json")).equals(verified.manifestSha256())) {
            throw new IOException("Selected path source verification does not match its captured generation");
        }

        var heads = new HashMap<String, Revision>();
        for (var source : verified.sources()) {
            String map = source.input().mapId();
            if (!MapIds.valid(map)) throw new IOException("Invalid selected map ID");
            var revision = source.stagedHead();
            if (!revision.mapId().equals(source.input().sourceMapId())) throw new IOException("Selected source map identity differs");
            if (source.input().filename().equals("map.json")) heads.put(map, revision);
            else heads.putIfAbsent(map, revision);
        }
        return new CapturedGeneration(verified.engine(), Map.copyOf(heads));
    }

    static void requirePublications(Path staged, H2SourceDatabase db, Map<String, Revision> imported,
            Map<String, Manifest> current, boolean verifyPayloads) throws IOException, SQLException {
        requirePublications(read(staged.resolve(ACTIVATION), Activation.class), db, imported, current, verifyPayloads);
    }

    private static void requirePublications(Activation activation, H2SourceDatabase db, Map<String, Revision> imported,
            Map<String, Manifest> current, boolean verifyPayloads) throws IOException, SQLException {
        var captured = new java.util.HashSet<String>();
        activation.releases().forEach(release -> captured.add(release.mapId()));
        activation.drafts().forEach(draft -> captured.add(draft.mapId()));
        if (!captured.equals(imported.keySet())) throw new IOException("Activation map inventory differs");

        for (var initial : activation.drafts()) {
            try (var opened = NamedMapDrafts.openPersistedDraft(db, initial.mapId())) {
                var live = imported.get(initial.mapId());
                if (opened == null || opened.definition().revision() < initial.metadataRevision()
                        || !live.mapId().equals(initial.source().mapId()) || live.ordinal() < initial.source().ordinal()) {
                    throw new IOException("Missing activated draft for " + initial.mapId());
                }
            }
        }
        for (var expected : activation.releases()) {
            String map = expected.mapId();
            var head = current.get(map);
            if (head == null) throw new IOException("Missing publication head for " + map);

            var repository = db.publications();
            var initial = repository.committedManifest(expected.operation()).orElseThrow(() ->
                new IOException("Missing initial publication for " + map));
            if (!initial.intent().source().mapId().equals(imported.get(map).mapId())
                    || !release(map, initial).equals(expected)) {
                throw new IOException("Initial publication receipts differ for " + map);
            }
            if (!head.intent().id().equals(expected.operation())
                    && (!head.intent().source().mapId().equals(initial.intent().source().mapId())
                        || head.intent().source().ordinal() < initial.intent().source().ordinal()
                        || !head.artifacts().keySet().containsAll(
                            Set.of(ArtifactKind.MAP_DEFINITION, ArtifactKind.ACOUSTIC, ArtifactKind.MATCH_TEMPLATE)))) {
                throw new IOException("Replacement publication is inconsistent for " + map);
            }
            if (verifyPayloads) {
                var checked = repository.manifest(expected.operation()).orElseThrow();
                if (checked.unavailableReason().isPresent()) throw new IOException(checked.unavailableReason().orElseThrow());
            }
        }
    }

    private static Release release(String mapId, Manifest manifest) {
        var receipts = manifest.artifacts().entrySet().stream().sorted(Map.Entry.comparingByKey())
            .map(entry -> new Receipt(entry.getKey().name(), entry.getValue().bindingDigest().hex())).toList();
        return new Release(mapId, manifest.intent().id(), receipts);
    }

    private static void requireEmptyDefault(Path database) throws IOException, SQLException {
        if (Files.notExists(database, LinkOption.NOFOLLOW_LINKS)) return;
        if (!Files.isDirectory(database, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid default source database");
        try (var opened = H2SourceDatabase.openForRestore(database)) {
            boolean populated = opened.read(connection -> Jdbc.one(connection, """
                SELECT EXISTS (SELECT 1 FROM map_catalog) OR EXISTS (SELECT 1 FROM publication_blob)
                """, row -> row.getBoolean(1)));
            if (populated) throw new IOException("Default H2 storage already contains data. Merge or restore it before activation.");
        }
    }

    static Path generation(Path root, String name) throws IOException {
        if (!MapIds.valid(name)) throw new IOException("Invalid path source generation name");
        Path directory = root.resolve("generations");
        Path staged = directory.resolve(name);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(staged, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The staged generation must be a local directory: " + staged);
        }
        return staged;
    }

    static boolean hasActivationRecord(Path root) throws IOException {
        if (!Files.notExists(root.resolve(ACTIVATION), LinkOption.NOFOLLOW_LINKS)) return true;
        var generations = root.resolve("generations");
        if (Files.notExists(generations, LinkOption.NOFOLLOW_LINKS)) return false;
        if (!Files.isDirectory(generations, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid source generation directory");
        try (var entries = Files.list(generations)) {
            return entries.filter(entry -> Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS))
                .anyMatch(entry -> !Files.notExists(entry.resolve(ACTIVATION), LinkOption.NOFOLLOW_LINKS));
        }
    }

    static FileChannel lock(Path path) throws IOException {
        var channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try {
            if (channel.tryLock() != null) return channel;
            throw new IOException("Path source storage already has an owner: " + path.getParent());
        } catch (IOException | RuntimeException failure) {
            try { channel.close(); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            if (failure instanceof OverlappingFileLockException) {
                throw new IOException("Path source storage already has an owner: " + path.getParent(), failure);
            }
            throw failure;
        }
    }

    private static void requireMatchingIntent(Path path, Selection selector) throws IOException {
        if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS) && !read(path, Activation.class).selector().equals(selector)) {
            throw new IOException("Another path source activation needs reconciliation: " + path);
        }
    }

    private static void installRecord(Path target, Activation record, String document) throws IOException {
        if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            writeAtomic(target, document);
        } else {
            if (!record.equals(read(target, Activation.class))) throw new IOException("Activation evidence changed: " + target);
            DurableFiles.forceFile(target);
            DurableFiles.forceDirectory(target.getParent());
        }
    }

    private static <T> T read(Path file, Class<T> type) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing regular file " + file);
        return StrictJson.decode(StrictJson.read(file, MAX_SELECTION_BYTES), type);
    }

    private static void writeAtomic(Path target, String text) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), "." + target.getFileName() + "-", ".tmp");
        try {
            Files.writeString(temporary, text);
            DurableFiles.forceFile(temporary);
            DurableFiles.forceDirectory(target.getParent());
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            DurableFiles.forceDirectory(target.getParent());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
