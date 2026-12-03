package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.packageio.PathSourcePackage;
import net.methanium.veiled.map.packageio.PathSourcePackage.Manifest;
import net.methanium.veiled.map.packageio.PathSourcePackage.Origin;
import net.methanium.veiled.map.validation.PathSourceValidation;

public final class PathSourcePackageImport implements PathSourcePackage.Visitor {
    private record Verification(Manifest manifest, StagedPathSourceImport.Engine engine) {}

    private final H2SourceDatabase database;
    private final ArrayList<Change> changes = new ArrayList<>(PathSourcePackage.PAGE.rows());
    private Revision revision;
    private long nextOrder;

    private PathSourcePackageImport(H2SourceDatabase database) { this.database = database; }

    public static final class TemporarySource implements AutoCloseable {
        private final Path directory;
        private final H2SourceDatabase database;
        private final Manifest manifest;

        private TemporarySource(Path directory, H2SourceDatabase database, Manifest manifest) {
            this.directory = directory;
            this.database = database;
            this.manifest = manifest;
        }

        public Manifest manifest() {
            return manifest;
        }

        public View pin() {
            return database.repository().pin(manifest.origin().revision());
        }

        @Override
        public void close() throws IOException {
            try (Closeable cleanup = () -> FileTreeOps.deleteTree(directory); database) {
            } catch (SQLException failure) {
                throw new IOException("Could not close the package source index", failure);
            }
        }
    }

    public static TemporarySource openTemporary(Path input, IoCancellation cancellation) throws IOException {
        cancellation.check();
        Path directory = Files.createTempDirectory("veiled-package-source-");
        H2SourceDatabase database = null;
        try {
            try {
                database = H2SourceDatabase.create(directory, 1);
            } catch (SQLException failure) {
                throw new IOException("Could not index the package navigation source", failure);
            }
            var manifest = load(input, database, cancellation);
            try (var view = database.repository().pin(manifest.origin().revision())) {
                validate(view, manifest, cancellation);
            }
            return new TemporarySource(directory, database, manifest);
        } catch (Throwable failure) {
            if (database != null) ResourceCleanup.closeAfterFailure(database, failure);
            ResourceCleanup.closeAfterFailure(() -> FileTreeOps.deleteTree(directory), failure);
            throw failure;
        }
    }

    static Manifest stage(Path input, Path output, IoCancellation cancellation) throws IOException, SQLException {
        Path target = output.toAbsolutePath().normalize();
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Source import destination already exists");
        Path staging = Files.createTempDirectory(target.getParent(), ".source-package-import-");
        try {
            Path database = Files.createDirectory(staging.resolve("database"));
            Manifest manifest;
            try (var owner = H2SourceDatabase.create(database, 1)) {
                manifest = load(input, owner, cancellation);
            }
            StagedPathSourceImport.Engine engine;
            try (var reopened = H2SourceDatabase.open(database, 1)) {
                var revision = manifest.origin().revision();
                var repository = reopened.repository();
                if (!repository.draftHead(revision.mapId()).equals(revision)) throw new IOException("Imported draft head differs");
                try (var pinned = repository.pin(revision); var current = repository.current(revision)) {
                    validate(pinned, manifest, cancellation);
                    PathSourcePackage.reconcile(current, manifest, cancellation);
                }
                engine = StagedPathSourceImport.databaseIdentity(reopened);
            }
            DurableFiles.writeUtf8(staging.resolve("source-package-verification.json"),
                StrictJson.GSON.toJson(new Verification(manifest, engine)) + "\n");
            DurableFiles.forceTree(staging, cancellation);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Source import destination already exists");
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
            DurableFiles.forceDirectory(target.getParent());
            return manifest;
        } finally {
            FileTreeOps.deleteTree(staging);
        }
    }

    private static Manifest load(Path input, H2SourceDatabase database, IoCancellation cancellation) throws IOException {
        var loader = new PathSourcePackageImport(database);
        var manifest = PathSourcePackage.read(input, cancellation, loader);
        loader.finish(manifest, cancellation);
        return manifest;
    }

    private static void validate(View view, Manifest manifest, IoCancellation cancellation) throws IOException {
        PathSourceValidation.validate(view, PathSourcePackage.PAGE, cancellation::check);
        PathSourcePackage.reconcile(view, manifest, cancellation);
    }

    @Override public void begin(Origin origin) throws IOException {
        revision = origin.revision();
        database.repository().createMap(revision.mapId());
        if (revision.ordinal() == 0) return;

        write(connection -> Jdbc.update(connection, """
            INSERT INTO source_revision (map_id, ordinal, parent_ordinal, identity_high_water, mutation_digest, retained)
            VALUES (?, ?, 0, -1, ?, TRUE)
            """, revision.mapId(), revision.ordinal(), new byte[32]));
    }

    @Override public void tombstone(Tombstone tombstone) throws IOException {
        add(new Delete(tombstone.kind(), tombstone.id()));
    }

    @Override public void value(Value value) throws IOException {
        add(new Put(value));
    }

    private void add(Change change) throws IOException {
        if (revision.ordinal() == 0) throw new IOException("Initial path source revision must be empty");
        changes.add(change);
        if (changes.size() == PathSourcePackage.PAGE.rows()) flush();
    }

    private void flush() throws IOException {
        if (changes.isEmpty()) return;
        write(connection -> {
            for (var change : changes) append(connection, change);
            return null;
        });
        changes.clear();
    }

    private void append(Connection connection, Change change) throws SQLException {
        var map = revision.mapId();
        long order = change instanceof Put(Policy policy) ? requireIdentity(connection, Kind.DESTINATION, policy.id()) : nextOrder++;
        if (change.kind() != Kind.POLICY) {
            Jdbc.update(connection, "INSERT INTO source_identity VALUES (?, ?, ?, ?, ?)",
                map, change.id(), change.kind().name(), order, revision.ordinal());
        }
        Value value = change instanceof Put put ? put.value() : null;
        if (value instanceof Approach approach) {
            requireIdentity(connection, Kind.DESTINATION, approach.destinationId());
            requireIdentity(connection, Kind.POINT, approach.pointId());
        }
        SourceTable.of(change.kind()).append(connection, map, change.id(), order, revision.ordinal(), value);
        if (value != null) SourceEdits.index(connection, map, order, value);
        if (value instanceof Link(var link)) SourceLinkCells.index(connection, map, order, link);
    }

    private long requireIdentity(Connection connection, Kind kind, UUID id) throws SQLException {
        Long order = Jdbc.one(connection, """
            SELECT identity_order FROM source_identity WHERE map_id = ? AND object_id = ? AND object_kind = ?
            """, row -> row.getLong(1), revision.mapId(), id, kind.name());
        if (order == null) throw new SQLException("Unknown " + kind + " identity in source package: " + id);
        return order;
    }

    private void finish(Manifest manifest, IoCancellation cancellation) throws IOException {
        flush();
        if (revision.ordinal() == 0) return;

        write(connection -> {
            if (PathSourcePackage.AUTHORED_FORMAT.equals(manifest.origin().format())) {
                AuthoredSourceImport.index(connection, revision, cancellation::check);
            }
            Jdbc.update(connection, "UPDATE source_revision SET identity_high_water = ?, mutation_digest = ? WHERE map_id = ? AND ordinal = ?",
                nextOrder - 1, HexFormat.of().parseHex(manifest.sha256()), revision.mapId(), revision.ordinal());
            return Jdbc.update(connection, "UPDATE map_catalog SET draft_ordinal = ?, next_identity_order = ? WHERE map_id = ?",
                revision.ordinal(), nextOrder, revision.mapId());
        });
    }

    private void write(H2SourceDatabase.Task<?> transaction) throws IOException {
        try {
            database.read(connection -> H2Transactions.write(connection, transaction));
        } catch (SQLException failure) {
            throw new IOException("Could not stage path source revision " + revision, failure);
        }
    }
}
