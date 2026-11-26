package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.LegacySourceReader.Input;
import net.methanium.veiled.map.persistence.LegacySourceReader.UnresolvedBinding;
import net.methanium.veiled.map.persistence.PathSourceRepository;

public final class StagedPathSourceImport {
    private static final int IMPORT_SCHEMA = 1;
    private static final int BATCH_ROWS = 128;
    private static final UUID IMPORT_ACTOR = LegacySourceReader.identity("import-actor");
    static final Allowance PAGE = new Allowance(BATCH_ROWS, BATCH_ROWS * 1_024L, BATCH_ROWS * 2);

    record Manifest(int importSchema, List<Input> inputs) {}
    record Engine(String version, int schema, String migrationDigest, String schemaDigest) {}
    record Imported(Input input, Revision stagedHead, List<UnresolvedBinding> unresolvedBindings) {}
    record Verification(String manifestSha256, Engine engine, List<Imported> sources) {}

    static Engine databaseIdentity(H2SourceDatabase database) throws SQLException {
        return database.read(connection -> Jdbc.one(connection, "SELECT * FROM veiled_schema", row ->
            new Engine(row.getString("engine_version"), row.getInt("schema_version"),
                HexFormat.of().formatHex(row.getBytes("migration_digest")),
                HexFormat.of().formatHex(row.getBytes("schema_digest")))));
    }

    private StagedPathSourceImport() {}

    static Verification readResolvedVerification(Path report) throws IOException {
        if (!Files.isRegularFile(report, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing staged verification " + report);
        var json = StrictJson.read(report, PathSourceStorage.MAX_SELECTION_BYTES);
        if (json.has("sources") && json.get("sources").isJsonArray()) {
            for (var source : json.getAsJsonArray("sources")) {
                if (!source.isJsonObject()) continue;
                var entry = source.getAsJsonObject();
                if (entry.has("unresolvedBindings") && entry.get("unresolvedBindings").isJsonArray()
                        && !entry.getAsJsonArray("unresolvedBindings").isEmpty()) {
                    var input = StrictJson.decode(entry.getAsJsonObject("input"), Input.class);
                    throw unresolved(input);
                }
            }
        }
        return StrictJson.decode(json, Verification.class);
    }

    static IOException unresolved(Input input) {
        return new IOException("Unresolved legacy bindings in " + input.mapId() + "/" + input.filename()
            + ". Repair the original map in the legacy editor and stage a fresh generation.");
    }

    public static void main(String[] args) throws IOException, SQLException {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: stagePathSource <stopped-server-maps-directory> <staging-directory>");
        }
        System.out.println(stage(Path.of(args[0]), Path.of(args[1])));
    }

    public static Path stage(Path legacyMaps, Path staging) throws IOException, SQLException {
        Path legacy = legacyMaps.toRealPath();
        Path generation = staging.toAbsolutePath().normalize();
        if (generation.getParent() == null) throw new IOException("Staging must have a parent directory");
        Path parent = generation.getParent().toRealPath();
        generation = parent.resolve(generation.getFileName());

        if (legacy.startsWith(generation) || generation.startsWith(legacy) || Files.isSymbolicLink(generation)) {
            throw new IOException("Staging and legacy maps must use separate directories");
        }
        if (Files.notExists(generation)) {
            Files.createDirectory(generation);
            DurableFiles.forceDirectory(parent);
        }
        try (var channel = FileChannel.open(generation.resolve(".import-lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
             var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Staged import already has an owner: " + generation);
            return stageLocked(legacy, generation);
        } catch (java.nio.channels.OverlappingFileLockException failure) {
            throw new IOException("Staged import already has an owner: " + generation, failure);
        }
    }

    private static Path stageLocked(Path legacy, Path generation) throws IOException, SQLException {
        Path manifest = generation.resolve("inputs.json");
        Path database = generation.resolve("database");
        Path report = generation.resolve("verification.json");
        requireStagingLayout(generation);

        List<Input> inputs = capture(legacy);
        String canonical = StrictJson.GSON.toJson(new Manifest(IMPORT_SCHEMA, inputs));
        if (Files.notExists(manifest)) {
            if (Files.exists(database) || Files.exists(report)) {
                throw new IOException("Staged import is missing its input manifest: " + generation);
            }
            DurableFiles.writeUtf8(manifest, canonical);
        } else if (!matches(manifest, canonical)) {
            throw new IOException("Legacy maps differ from the captured manifest: " + manifest);
        }

        var heads = new ArrayList<Revision>();
        try (var owner = openStagingDatabase(database)) {
            var repository = owner.repository();
            for (var input : inputs) {
                try (var reader = openInput(legacy, input)) {
                    repository.ensureImportMap(input.sourceMapId());
                    Revision head = importSource(repository, input, reader);
                    PathSourceImportVerification.verify(repository, head, reader);
                    heads.add(head);
                }
            }
        }

        Path temporary = report.resolveSibling(report.getFileName() + ".tmp");
        verifyReopened(legacy, database, manifest, temporary, inputs, heads);
        if (!inputs.equals(capture(legacy))) throw new IOException("Legacy maps changed during staged import");
        DurableFiles.forceTree(database);
        DurableFiles.replace(temporary, report);
        return report;
    }

    private static void verifyReopened(Path legacy, Path database, Path manifest, Path report,
            List<Input> inputs, List<Revision> heads) throws IOException, SQLException {
        var gson = StrictJson.GSON;
        try (var reopened = H2SourceDatabase.open(database, 1);
             var json = gson.newJsonWriter(Files.newBufferedWriter(report,
                 StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS))) {
            long maps = reopened.read(connection -> Jdbc.one(connection, "SELECT COUNT(*) FROM map_catalog", row -> row.getLong(1)));
            if (maps != inputs.size()) throw new IOException("Staged map catalog differs from the input manifest");
            Engine engine = databaseIdentity(reopened);
            json.beginObject();
            json.name("manifestSha256").value(PackageHashes.sha256(manifest));
            json.name("engine");
            gson.toJson(engine, Engine.class, json);
            json.name("sources").beginArray();
            for (int i = 0; i < inputs.size(); i++) {
                var input = inputs.get(i);
                var head = heads.get(i);
                try (var reader = openInput(legacy, input)) {
                    PathSourceImportVerification.verify(reopened.repository(), head, reader);
                    gson.toJson(new Imported(input, head, reader.unresolvedBindings()), Imported.class, json);
                }
            }
            json.endArray();
            json.endObject();
        }
    }

    private static void requireStagingLayout(Path generation) throws IOException {
        var names = List.of(".import-lock", "database", "inputs.json", "inputs.json.tmp", "verification.json", "verification.json.tmp");
        try (var paths = Files.list(generation)) {
            for (var path : paths.toList()) {
                String name = path.getFileName().toString();
                boolean expectedType = name.equals("database") ? Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                    : Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
                if (!names.contains(name) || !expectedType) throw new IOException("Unexpected staging entry: " + path);
            }
        }
    }

    private static H2SourceDatabase openStagingDatabase(Path database) throws IOException, SQLException {
        if (Files.notExists(database)) {
            Files.createDirectory(database);
            DurableFiles.forceDirectory(database.getParent());
        }
        try (var entries = Files.list(database)) {
            if (entries.findAny().isEmpty()) return H2SourceDatabase.create(database, 1);
        }
        return H2SourceDatabase.open(database, 1);
    }

    private static boolean matches(Path manifest, String canonical) throws IOException {
        var expected = canonical.getBytes(StandardCharsets.UTF_8);
        if (Files.size(manifest) != expected.length) return false;
        try (var stream = Files.newInputStream(manifest, LinkOption.NOFOLLOW_LINKS)) {
            return Arrays.equals(expected, stream.readNBytes(expected.length + 1));
        }
    }

    static List<Input> capture(Path legacy) throws IOException {
        var inputs = new ArrayList<Input>();
        try (var directories = Files.list(legacy)) {
            for (var directory : directories.sorted().toList()) {
                if (!Files.isDirectory(directory)) continue;
                for (String filename : List.of("map.json", "draft.json")) {
                    var file = directory.resolve(filename);
                    if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) continue;
                    if (Files.isSymbolicLink(directory) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                        throw new IOException("Legacy map source must be a regular local file: " + file);
                    }
                    var captured = LegacySourceReader.capture(file);
                    try (var reader = captured.source()) {
                        inputs.add(captured.input());
                    }
                }
            }
        }
        return List.copyOf(inputs);
    }

    static LegacySourceReader openInput(Path legacy, Input expected) throws IOException {
        var captured = LegacySourceReader.capture(legacy.resolve(expected.mapId()).resolve(expected.filename()));
        if (!expected.equals(captured.input())) {
            captured.source().close();
            throw new IOException("Captured input changed: " + expected.mapId() + "/" + expected.filename());
        }
        return captured.source();
    }

    static void requireManifest(Path manifest, List<Input> inputs) throws IOException {
        if (!matches(manifest, StrictJson.GSON.toJson(new Manifest(IMPORT_SCHEMA, inputs)))) {
            throw new IOException("Legacy source differs from its staged input manifest");
        }
    }

    private static Revision importSource(PathSourceRepository repository, Input input, LegacySourceReader source)
            throws IOException {
        var lane = new ImportEdits(repository, input);
        var revision = source.revision();
        PathSourceImportVerification.visit(revision, source::points, page -> lane.batch(page.stream().map(Point::new).toList()));
        PathSourceImportVerification.visit(revision, source::links, page -> lane.batch(page.stream().map(Link::new).toList()));
        PathSourceImportVerification.visit(revision, source::destinations, lane::batch);
        PathSourceImportVerification.visit(revision, source::destinations, page -> lane.batch(page.stream()
            .map(destination -> source.policy(destination.id()).orElseThrow()).toList()));
        PathSourceImportVerification.visit(revision, source::approaches, lane::batch);
        return lane.head;
    }

    private static final class ImportEdits {
        private final PathSourceRepository repository;
        private final Input input;
        private Revision head;

        private ImportEdits(PathSourceRepository repository, Input input) {
            this.repository = repository;
            this.input = input;
            head = new Revision(input.sourceMapId(), 0);
        }

        private void batch(List<? extends Value> values) throws IOException {
            if (values.isEmpty()) return;
            var operation = LegacySourceReader.identity("batch/" + input.sha256() + "/" + head.ordinal());
            var edit = new Edit(head, operation, IMPORT_ACTOR,
                values.stream().<Change>map(Put::new).toList());
            var attempt = repository.edit(edit, BATCH_ROWS);
            Outcome outcome;
            switch (attempt) {
                case Confirmed confirmed -> {
                    outcome = confirmed.outcome();
                    if (confirmed.cleanupFailure().isPresent()) {
                        throw new IOException("Committed import batch " + operation + " had a cleanup failure; rerun to verify it",
                            confirmed.cleanupFailure().orElseThrow());
                    }
                }
                case Uncertain uncertain -> outcome = repository.outcome(edit).orElseThrow(() ->
                    new IOException("Import batch " + operation + " has an unresolved outcome; rerun the same import",
                        uncertain.failure()));
            }
            Revision expected = new Revision(head.mapId(), Math.incrementExact(head.ordinal()));
            if (outcome.kind() != OutcomeKind.APPLIED || !outcome.observed().equals(head)
                    || !outcome.committed().equals(Optional.of(expected))) {
                throw new IOException("Unexpected result for import batch " + operation + ": " + outcome);
            }
            head = expected;
        }
    }
}
