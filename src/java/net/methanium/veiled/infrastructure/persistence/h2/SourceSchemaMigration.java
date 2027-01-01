package net.methanium.veiled.infrastructure.persistence.h2;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.Selection;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;

final class SourceSchemaMigration {
    static final int AUTHORED_SELECTOR_VERSION = 4;
    private static final int RUNTIME_PREPARATION_SELECTOR_VERSION = 5;
    private static final int REVISION_AGE_SELECTOR_VERSION = 6;
    private static final int OPTICAL_PUBLICATION_SELECTOR_VERSION = 7;
    private static final int LINK_PREFERENCE_SELECTOR_VERSION = 8;
    private static final String STORE = "map-source.mv.db";
    private static final String EVIDENCE = "source-schema-migration.json";

    record Receipt(UUID operation, String generation, List<Selection> predecessors, String predecessorSha256,
            String targetSha256, StagedPathSourceImport.Engine source, StagedPathSourceImport.Engine target,
            List<NativeGenerationSchema.Identity> nativeIdentities) {
        Receipt {
            predecessors = List.copyOf(predecessors);
            nativeIdentities = List.copyOf(nativeIdentities);
            if (predecessors.size() > 1 || nativeIdentities.size() > 1) {
                throw new IllegalArgumentException("Invalid migration predecessor");
            }
        }

        Selection predecessor() { return predecessors.isEmpty() ? null : predecessors.getFirst(); }
        NativeGenerationSchema.Identity nativeIdentity() { return nativeIdentities.isEmpty() ? null : nativeIdentities.getFirst(); }
    }

    private SourceSchemaMigration() {}

    static Selection activate(Path directory, UUID operation) throws IOException, SQLException {
        return activate(directory, operation, H2SourceDatabase.SCHEMA_VERSION);
    }

    static Selection activate(Path directory, UUID operation, int targetSchema) throws IOException, SQLException {
        int selectorVersion = selectorVersion(targetSchema);
        Path root = directory.toRealPath();
        try (var owner = SourceGenerationActivation.lock(root.resolve(".owner-lock"))) {
            NativeMigrationPreparation.requireSettled(root);
            Path selector = root.resolve("selected.json");
            var previous = readSelection(selector);
            if (previous != null) {
                if (isSchemaSelector(previous)) {
                    var previousMigration = receipt(root, previous);
                    if (previousMigration.operation().equals(operation)) return previous;
                    if (previous.version() >= selectorVersion) throw new IOException("Source schema is already migrated");
                } else if (previous.version() != 2 && previous.version() != NativeGenerationMigration.SELECTOR_VERSION) {
                    throw new IOException("Unknown source generation selector");
                }
            }
            if (previous == null && SourceGenerationActivation.hasActivationRecord(root)) {
                throw new IOException("Legacy activation must settle before source schema migration");
            }

            var provenance = previous == null ? null : SourceGenerationActivation.selectedProvenance(root, previous);
            Path source = previous == null ? root.resolve("database")
                : SourceGenerationActivation.generation(root, previous.generation()).resolve("database");
            if (!Files.isRegularFile(source.resolve(".veiled-h2-source"), NOFOLLOW_LINKS)) {
                throw new IOException("Missing source database owner marker");
            }
            Path generations = root.resolve("generations");
            DurableFiles.createDirectories(generations);
            if (!Files.isDirectory(generations, NOFOLLOW_LINKS)) throw new IOException("Invalid source generations directory");
            String name = "source-schema-" + operation;
            Path target = generations.resolve(name);
            if (Files.notExists(target, NOFOLLOW_LINKS)) {
                stage(generations, target, source, previous, provenance, operation, name, targetSchema);
            }

            var evidencePath = SourceGenerationActivation.generation(root, name).resolve(EVIDENCE);
            var evidenceHash = NativeGenerationMigration.hashFile(evidencePath);
            var evidence = readReceipt(evidencePath);
            int stagedSchema = evidence.target().schema();
            if (stagedSchema < 2 || stagedSchema > targetSchema) {
                throw new IOException("Staged source schema is outside the requested migration");
            }
            var selected = new Selection(selectorVersion(stagedSchema), name, evidenceHash);
            requireReceipt(selected, evidence);
            if (!Objects.equals(previous, evidence.predecessor()) || !operation.equals(evidence.operation())
                    || provenance != null && (!provenance.expectedEngine().equals(evidence.source())
                        || !Objects.equals(provenance.nativeIdentity(), evidence.nativeIdentity()))) {
                throw new IOException("Source schema migration belongs to a different predecessor");
            }
            try (var sourceOwner = SourceGenerationActivation.lock(source.resolve(".veiled-h2-source"))) {
                if (!evidence.predecessorSha256().equals(NativeGenerationMigration.hashFile(source.resolve(STORE)))) {
                    throw new IOException("Source changed during schema migration");
                }
                Path database = target.resolve("database");
                if (!evidence.targetSha256().equals(NativeGenerationMigration.hashFile(database.resolve(STORE)))) {
                    throw new IOException("Source schema migration target changed before activation");
                }
                Path staging = Files.createTempFile(root, ".source-schema-selection-", ".tmp");
                try {
                    Files.writeString(staging, StrictJson.GSON.toJson(selected) + "\n");
                    DurableFiles.forceFile(staging);
                    Files.move(staging, selector, ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    DurableFiles.forceDirectory(root);
                } finally {
                    Files.deleteIfExists(staging);
                }
            }
            return selected;
        }
    }

    private static void stage(Path generations, Path target, Path source, Selection previous,
            SourceGenerationActivation.SelectedProvenance provenance, UUID operation, String name, int targetSchema)
            throws IOException, SQLException {
        Path staging = Files.createTempDirectory(generations, ".source-schema-");
        try {
            Path database = staging.resolve("database");
            String predecessor;
            try (var sourceOwner = SourceGenerationActivation.lock(source.resolve(".veiled-h2-source"))) {
                predecessor = NativeGenerationMigration.hashFile(source.resolve(STORE));
                NativeGenerationMigration.copyDatabaseTree(source, database);
            }

            StagedPathSourceImport.Engine oldEngine;
            NativeGenerationSchema.Identity nativeIdentity;
            try (var copy = H2SourceDatabase.openForRestore(database)) {
                oldEngine = StagedPathSourceImport.databaseIdentity(copy);
                if (oldEngine.schema() >= targetSchema) throw new IOException("Source schema is already migrated");
                if (provenance != null) {
                    provenance.verifyActivation(copy, provenance.verify(copy));
                } else if (copy.nativeGeneration() != null) {
                    throw new IOException("Unselected source database contains a native generation identity");
                }
                copy.verifyNativeMigrationSource();
                nativeIdentity = copy.nativeGeneration();
                copy.read(connection -> {
                    if (Jdbc.one(connection, "SELECT publication_id FROM publication_intent WHERE state = 'PENDING' FETCH FIRST ROW ONLY",
                            row -> row.getObject(1, UUID.class)) != null) {
                        throw new SQLException("Pending publication must settle before source schema migration");
                    }
                    try {
                        H2SourceDatabase.upgradeSourceSchema(connection, oldEngine.schema(), targetSchema);
                    } catch (IOException failure) {
                        throw new SQLException("Cannot read the registered source schema", failure);
                    }
                    return null;
                });
            }

            StagedPathSourceImport.Engine engine;
            try (var copy = H2SourceDatabase.openForRestore(database)) {
                engine = StagedPathSourceImport.databaseIdentity(copy);
                if (engine.schema() != targetSchema || !Objects.equals(nativeIdentity, copy.nativeGeneration())) {
                    throw new IOException("Migrated source failed strict reopen");
                }
                copy.verifyNativeMigrationSource();
                Map<String, Revision> imported = Map.of();
                if (provenance != null) {
                    var successor = new SourceGenerationActivation.SelectedProvenance(
                        provenance.captured(), engine, nativeIdentity, provenance.legacyRoot());
                    imported = successor.verify(copy);
                    successor.verifyActivation(copy, imported);
                }
                var heads = SourceMapCatalogue.mergeHeads(imported, NamedMapDrafts.heads(copy));
                SourceMapCatalogue.loadPublicationMetadata(copy.publications(), heads);
            }
            var receipt = new Receipt(operation, name, previous == null ? List.of() : List.of(previous), predecessor,
                NativeGenerationMigration.hashFile(database.resolve(STORE)), oldEngine, engine,
                nativeIdentity == null ? List.of() : List.of(nativeIdentity));
            DurableFiles.writeUtf8(staging.resolve(EVIDENCE), StrictJson.GSON.toJson(receipt) + "\n");
            NativeGenerationMigration.commitStagedGeneration(staging, target);
        } finally {
            FileTreeOps.deleteTree(staging);
        }
    }

    static boolean isSchemaSelector(Selection selected) {
        return selectedSchema(selected) != 0;
    }

    private static int selectorVersion(int schema) {
        return switch (schema) {
            case 2 -> AUTHORED_SELECTOR_VERSION;
            case 3 -> RUNTIME_PREPARATION_SELECTOR_VERSION;
            case 4 -> REVISION_AGE_SELECTOR_VERSION;
            case 5 -> OPTICAL_PUBLICATION_SELECTOR_VERSION;
            case 6 -> LINK_PREFERENCE_SELECTOR_VERSION;
            default -> throw new IllegalArgumentException("Unregistered source schema target");
        };
    }

    private static int selectedSchema(Selection selected) {
        return switch (selected.version()) {
            case AUTHORED_SELECTOR_VERSION -> 2;
            case RUNTIME_PREPARATION_SELECTOR_VERSION -> 3;
            case REVISION_AGE_SELECTOR_VERSION -> 4;
            case OPTICAL_PUBLICATION_SELECTOR_VERSION -> 5;
            case LINK_PREFERENCE_SELECTOR_VERSION -> 6;
            default -> 0;
        };
    }

    static Receipt receipt(Path root, Selection selected) throws IOException {
        var path = SourceGenerationActivation.generation(root, selected.generation()).resolve(EVIDENCE);
        if (!selected.verificationSha256().equals(NativeGenerationMigration.hashFile(path))) {
            throw new IOException("Source schema selector receipt differs");
        }
        var evidence = readReceipt(path);
        requireReceipt(selected, evidence);
        return evidence;
    }

    private static Receipt readReceipt(Path path) throws IOException {
        return StrictJson.decode(StrictJson.read(path, PathSourceStorage.MAX_SELECTION_BYTES), Receipt.class);
    }

    private static void requireReceipt(Selection selected, Receipt evidence) throws IOException {
        int targetSchema = selectedSchema(selected);
        var predecessor = evidence.predecessor();
        if (targetSchema == 0 || !selected.generation().equals(evidence.generation())
                || evidence.source().schema() < 1 || evidence.source().schema() >= targetSchema
                || evidence.target().schema() != targetSchema || !evidence.source().version().equals(evidence.target().version())
                || predecessor != null && predecessor.version() != 2 && predecessor.version() != NativeGenerationMigration.SELECTOR_VERSION
                    && selectedSchema(predecessor) != evidence.source().schema()) {
            throw new IOException("Unregistered source schema migration receipt");
        }
    }

    private static Selection readSelection(Path selector) throws IOException {
        if (Files.notExists(selector, NOFOLLOW_LINKS)) return null;
        return StrictJson.decode(StrictJson.read(selector, PathSourceStorage.MAX_SELECTION_BYTES), Selection.class);
    }
}
