package net.methanium.veiled.infrastructure.persistence.h2;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.map.model.MapIds;

public final class NativeMigrationPreparation {
    static final String INTENT = "native-migration-intent.json";
    private static final String FORMAT = "veiled-native-migration-preparation-v1";

    record Predecessor(String generation, String selectorSha256, String databaseSha256,
            StagedPathSourceImport.Engine engine, boolean legacyActivated, Set<String> importedMaps) {}
    record Intent(String format, UUID operation, String target, String preservation, Predecessor predecessor) {}

    private NativeMigrationPreparation() {}

    public static void main(String[] args) throws IOException, SQLException {
        if (args.length < 2) throw usage();
        Path root = Path.of(args[1]);
        switch (args[0]) {
            case "inspect" -> {
                if (args.length != 2) throw usage();
                System.out.println(StrictJson.GSON.toJson(inspect(root)));
            }
            case "prepare" -> {
                if (args.length != 4) throw usage();
                System.out.println(StrictJson.GSON.toJson(prepare(root, UUID.fromString(args[2]), args[3])));
            }
            case "cancel" -> {
                if (args.length != 3) throw usage();
                cancel(root, UUID.fromString(args[2]));
            }
            case "activate" -> {
                if (args.length != 3) throw usage();
                NativeGenerationMigration.activate(root, UUID.fromString(args[2]));
            }
            default -> throw usage();
        }
    }

    private static IllegalArgumentException usage() {
        return new IllegalArgumentException("Usage: prepareNativeMigration inspect <stopped-source-root> | "
            + "prepare <stopped-source-root> <operation-uuid> <unused-target-generation> | "
            + "activate <stopped-source-root> <operation-uuid> | cancel <stopped-source-root> <operation-uuid>.");
    }

    static Predecessor inspect(Path directory) throws IOException, SQLException {
        Path root = directory.toRealPath();
        try (var owner = SourceGenerationActivation.lock(root.resolve(".owner-lock"))) {
            requireSettled(root);
            return capture(root);
        }
    }

    static Intent prepare(Path directory, UUID operation, String target) throws IOException, SQLException {
        if (operation == null || !MapIds.valid(target)) throw new IllegalArgumentException("Invalid migration identity");
        Path root = directory.toRealPath();
        Path intent = root.resolve(INTENT);
        try (var owner = SourceGenerationActivation.lock(root.resolve(".owner-lock"))) {
            if (!Files.notExists(intent, LinkOption.NOFOLLOW_LINKS)) {
                var existing = read(intent);
                if (!operation.equals(existing.operation()) || !target.equals(existing.target())) {
                    throw new IOException("Another native migration preparation needs reconciliation");
                }
                requireUnusedTarget(root, target);
                requireUnchanged(root, existing);
                DurableFiles.forceFile(intent);
                DurableFiles.forceDirectory(root);
                return existing;
            }
            requireUnusedTarget(root, target);
            var prepared = new Intent(FORMAT, operation, target, "retain-source", capture(root));
            Path temporary = Files.createTempFile(root, ".native-migration-", ".tmp");
            try {
                Files.writeString(temporary, StrictJson.GSON.toJson(prepared) + "\n");
                DurableFiles.forceFile(temporary);
                DurableFiles.forceDirectory(root);
                Files.move(temporary, intent, StandardCopyOption.ATOMIC_MOVE);
                DurableFiles.forceDirectory(root);
            } finally {
                Files.deleteIfExists(temporary);
            }
            return prepared;
        }
    }

    static void cancel(Path directory, UUID operation) throws IOException {
        Path root = directory.toRealPath();
        try (var owner = SourceGenerationActivation.lock(root.resolve(".owner-lock"))) {
            Path intent = root.resolve(INTENT);
            var prepared = read(intent);
            if (!prepared.operation().equals(operation)) throw new IOException("Migration operation differs");
            requireUnusedTarget(root, prepared.target());
            requireUnchanged(root, prepared);
            NativeGenerationMigration.discardStaging(root, prepared, intent);
            Files.delete(intent);
            DurableFiles.forceDirectory(root);
        }
    }

    static void requireSettled(Path root) throws IOException {
        if (!Files.notExists(root.resolve(INTENT), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Native storage migration preparation needs reconciliation. "
                + "Inspect its intent and rerun prepareNativeMigration offline; ordinary open and legacy activation are blocked.");
        }
    }

    private static Predecessor capture(Path root) throws IOException, SQLException {
        Path selected = root.resolve("selected.json");
        String generation = null;
        String selectorHash = null;
        StagedPathSourceImport.Engine verifiedEngine = null;
        Set<String> imported = Set.of();
        if (!Files.notExists(selected, LinkOption.NOFOLLOW_LINKS)) {
            requireRegular(selected);
            var selection = StrictJson.decode(StrictJson.read(selected, PathSourceStorage.MAX_SELECTION_BYTES),
                PathSourceStorage.Selection.class);
            if (selection.version() != 2) throw new IOException("Unsupported predecessor selector format");
            generation = selection.generation();
            Path staged = SourceGenerationActivation.generation(root, generation);
            SourceGenerationActivation.requireCommitted(root, staged, selection);
            Path report = staged.resolve("verification.json");
            Path inputs = staged.resolve("inputs.json");
            requireRegular(report);
            requireRegular(inputs);
            var verification = StagedPathSourceImport.readResolvedVerification(report);
            if (!selection.verificationSha256().equals(PackageHashes.sha256(report))
                    || !verification.manifestSha256().equals(PackageHashes.sha256(inputs))) {
                throw new IOException("Predecessor legacy verification differs");
            }
            imported = verification.sources().stream().map(source -> source.input().mapId())
                .collect(Collectors.toUnmodifiableSet());
            if (imported.stream().anyMatch(name -> !MapIds.valid(name))) throw new IOException("Invalid imported map name");
            verifiedEngine = verification.engine();
            selectorHash = PackageHashes.sha256(selected);
        } else if (SourceGenerationActivation.hasActivationRecord(root)) {
            throw new IOException("Legacy activation needs reconciliation before native migration preparation");
        }
        Path database = database(root, generation);
        StagedPathSourceImport.Engine engine;
        try (var source = H2SourceDatabase.openForRestore(database)) {
            source.verifyNativeMigrationSource();
            if (source.nativeGeneration() != null) throw new IOException("No registered adapter for a native-v2 predecessor");
            engine = StagedPathSourceImport.databaseIdentity(source);
            if (verifiedEngine != null && !verifiedEngine.equals(engine)) throw new IOException("Predecessor engine differs");
        }
        return new Predecessor(generation, selectorHash, databaseHash(database), engine, generation != null, imported);
    }

    static void requireUnchanged(Path root, Intent intent) throws IOException {
        var predecessor = intent.predecessor();
        Path selected = root.resolve("selected.json");
        if (predecessor.selectorSha256() == null) {
            if (!Files.notExists(selected, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Predecessor selector appeared");
        } else {
            requireRegular(selected);
            if (!predecessor.selectorSha256().equals(PackageHashes.sha256(selected))) throw new IOException("Predecessor selector changed");
        }
        if (!predecessor.databaseSha256().equals(databaseHash(database(root, predecessor.generation()))))
            throw new IOException("Predecessor database changed");
    }

    private static String databaseHash(Path database) throws IOException {
        Path marker = database.resolve(".veiled-h2-source");
        requireRegular(marker);
        try (var sourceOwner = SourceGenerationActivation.lock(marker)) {
            Path store = database.resolve("map-source.mv.db");
            requireRegular(store);
            return PackageHashes.sha256(store);
        }
    }

    static Intent read(Path file) throws IOException {
        requireRegular(file);
        var encoded = StrictJson.read(file, PathSourceStorage.MAX_SELECTION_BYTES);
        Intent intent;
        try {
            intent = StrictJson.GSON.fromJson(encoded, Intent.class);
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid native migration preparation", invalid);
        }
        if (intent == null || !encoded.equals(StrictJson.GSON.toJsonTree(intent))) {
            throw new IOException("Invalid native migration preparation fields");
        }
        if (!FORMAT.equals(intent.format()) || intent.operation() == null || intent.target() == null
                || !MapIds.valid(intent.target())
                || !"retain-source".equals(intent.preservation()) || intent.predecessor() == null
                || !digest(intent.predecessor().databaseSha256()) || intent.predecessor().engine() == null
                || intent.predecessor().importedMaps() == null) throw new IOException("Invalid native migration preparation");
        var predecessor = intent.predecessor();
        if ((predecessor.generation() == null) != (predecessor.selectorSha256() == null)
                || predecessor.legacyActivated() != (predecessor.generation() != null)
                || predecessor.generation() != null && (!MapIds.valid(predecessor.generation()) || !digest(predecessor.selectorSha256()))
                || !predecessor.legacyActivated() && !predecessor.importedMaps().isEmpty()
                || predecessor.importedMaps().stream().anyMatch(name -> !MapIds.valid(name))) {
            throw new IOException("Invalid native migration provenance");
        }
        return intent;
    }

    private static boolean digest(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    static Path database(Path root, String generation) throws IOException {
        Path database = generation == null ? root.resolve("database")
            : SourceGenerationActivation.generation(root, generation).resolve("database");
        if (!Files.isDirectory(database, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing predecessor database");
        return database;
    }

    private static void requireUnusedTarget(Path root, String target) throws IOException {
        if (!MapIds.valid(target)) throw new IOException("Invalid target generation");
        Path generations = root.resolve("generations");
        if (!Files.notExists(generations, LinkOption.NOFOLLOW_LINKS)
                && !Files.isDirectory(generations, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid generations directory");
        if (!Files.notExists(generations.resolve(target), LinkOption.NOFOLLOW_LINKS)) throw new IOException("Target generation already exists");
    }

    private static void requireRegular(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing regular file " + file);
    }
}
