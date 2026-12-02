package net.methanium.veiled.infrastructure.persistence.h2;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.Properties;
import java.util.stream.Collectors;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

public final class H2ProfileDatabase implements AutoCloseable {
    @FunctionalInterface
    public interface Task<T> {
        T run(Connection connection) throws SQLException, IOException;
    }

    public static final class UnknownCommitException extends IOException {
        private UnknownCommitException(Throwable cause) {
            super("Profile database commit outcome is unknown", cause);
        }
    }

    private final org.h2.Driver driver = new org.h2.Driver();
    private final String engine;
    private final String url;
    private final Connection keeper;
    private final String expectedLegacyDigest;
    private final H2SchemaFingerprint.CanonicalSchema expectedStructure;

    public H2ProfileDatabase(Path directory, String name, String schema, Task<Void> importLegacy) throws IOException {
        Path root = directory.toRealPath();
        if (!name.matches("[a-z-]+") || root.toString().chars().anyMatch(value -> ";\\\r\n\u0000".indexOf(value) >= 0)) {
            throw new IOException("Unsafe H2 profile database path");
        }
        try (var resource = H2ProfileDatabase.class.getResourceAsStream("/veiled-persistence/h2-version.txt")) {
            if (resource == null) throw new IOException("Missing pinned H2 version resource");
            engine = new String(resource.readAllBytes(), StandardCharsets.US_ASCII).strip();
        }
        if (!engine.equals(org.h2.engine.Constants.VERSION)) throw new IOException("Profile database requires H2 " + engine);

        try (var reference = connect("jdbc:h2:mem:")) {
            install(reference, schema);
            expectedLegacyDigest = digest(H2SchemaFingerprint.script(reference, H2SchemaFingerprint.Scope.PROFILE)
                .stream().filter(command -> !command.startsWith("--"))
                .map(command -> command.replaceFirst("^CREATE MEMORY TABLE ", "CREATE CACHED TABLE "))
                .sorted().collect(Collectors.joining("\n")));
            expectedStructure = H2SchemaFingerprint.read(reference, H2SchemaFingerprint.Scope.PROFILE);
        } catch (SQLException failure) {
            throw new IOException("Could not verify pinned profile schema", failure);
        }

        Path database = root.resolve(name + ".mv.db");
        Path active = root.resolve("." + name + ".active");
        String migrationDigest = digest(schema);
        url = url(root.resolve(name), true);
        try {
            if (Files.exists(database, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(database, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Unsafe profile database file");
            } else {
                if (Files.exists(active, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Active profile database is missing: " + database);
                stage(root.resolve("." + name + "-import"), database, schema, migrationDigest, importLegacy);
            }
            var opened = connect(url);
            try {
                configure(opened);
                verify(opened, migrationDigest);
                if (!Files.exists(active, LinkOption.NOFOLLOW_LINKS)) DurableFiles.writeUtf8(active, "1\n");
                keeper = opened;
            } catch (IOException | SQLException | RuntimeException failure) {
                try { opened.close(); }
                catch (SQLException closeFailure) { failure.addSuppressed(closeFailure); }
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IOException("Could not open profile database " + database, failure);
        }
    }

    private void stage(Path staging, Path database, String schema, String migrationDigest, Task<Void> importLegacy)
            throws IOException, SQLException {
        Path file = staging.resolveSibling(staging.getFileName() + ".mv.db");
        Files.deleteIfExists(file);
        try {
            try (var connection = connect(url(staging, false))) {
                configure(connection);
                install(connection, schema);
                String schemaDigest = schemaDigest(connection);
                connection.setAutoCommit(false);
                importLegacy.run(connection);
                Jdbc.update(connection, "INSERT INTO profile_schema VALUES (1, ?, ?, ?)", engine, migrationDigest, schemaDigest);
                connection.commit();
            }
            try (var connection = connect(url(staging, true))) {
                verify(connection, migrationDigest);
            }
            DurableFiles.forceFile(file);
            Files.move(file, database, StandardCopyOption.ATOMIC_MOVE);
            DurableFiles.forceDirectory(database.getParent());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void install(Connection connection, String schema) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                CREATE TABLE profile_schema (
                    version INT PRIMARY KEY CHECK (version = 1),
                    engine VARCHAR(64) NOT NULL,
                    migration_digest CHAR(64) NOT NULL,
                    schema_digest CHAR(64) NOT NULL
                )
                """);
            for (String ddl : schema.split(";")) {
                if (!ddl.isBlank()) statement.execute(ddl);
            }
        }
    }

    public <T> T run(Task<T> task) throws IOException {
        boolean committed = false;
        T result = null;
        try (var connection = connect(url)) {
            connection.setAutoCommit(false);
            try {
                result = task.run(connection);
            } catch (IOException | SQLException | RuntimeException failure) {
                rollback(connection, failure);
                throw failure;
            }

            try {
                connection.commit();
                committed = true;
            } catch (SQLException | RuntimeException failure) {
                rollback(connection, failure);
                throw new UnknownCommitException(failure);
            }
        } catch (SQLException | RuntimeException failure) {
            if (!committed) {
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new IOException("Profile database operation failed", failure);
            }
            Veiled.LOGGER.warn("Profile database operation committed, but connection close failed", failure);
        }
        return result;
    }

    private static void rollback(Connection connection, Throwable failure) {
        try {
            connection.rollback();
        } catch (SQLException | RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
    }

    private static String url(Path database, boolean existing) {
        return "jdbc:h2:file:" + database + ";DB_CLOSE_ON_EXIT=FALSE;TRACE_LEVEL_FILE=0" + (existing ? ";IFEXISTS=TRUE" : "");
    }

    private Connection connect(String url) throws SQLException {
        var options = new Properties();
        options.setProperty("user", "sa");
        return driver.connect(url, options);
    }

    private void configure(Connection connection) throws SQLException {
        var metadata = connection.getMetaData();
        if (!"H2".equals(metadata.getDatabaseProductName()) || !metadata.getDatabaseProductVersion().startsWith(engine + " ")
                || !metadata.getDriverVersion().startsWith(engine + " ")) {
            throw new SQLException("Unexpected H2 profile database engine");
        }
        try (var statement = connection.createStatement()) {
            statement.execute("SET WRITE_DELAY 0");
        }
    }

    private void verify(Connection connection, String migrationDigest) throws SQLException {
        Boolean verified = Jdbc.one(connection, "SELECT * FROM profile_schema WHERE version = 1",
            row -> engine.equals(row.getString("engine")) && migrationDigest.equals(row.getString("migration_digest"))
                && expectedLegacyDigest.equals(row.getString("schema_digest")));
        if (!Boolean.TRUE.equals(verified)
                || !expectedStructure.matches(H2SchemaFingerprint.read(connection, H2SchemaFingerprint.Scope.PROFILE))) {
            throw new SQLException("H2 profile schema or engine has changed");
        }
    }

    private static String schemaDigest(Connection connection) throws SQLException {
        return digest(H2SchemaFingerprint.script(connection, H2SchemaFingerprint.Scope.PROFILE)
            .stream().filter(command -> !command.startsWith("--")).sorted().collect(Collectors.joining("\n")));
    }

    private static String digest(String value) {
        return HexFormat.of().formatHex(PackageHashes.sha256Digest().digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    @Override
    public void close() throws IOException {
        try (keeper; var statement = keeper.createStatement()) {
            statement.execute("SHUTDOWN");
        } catch (SQLException failure) {
            throw new IOException("Could not close H2 profile database", failure);
        }
    }
}
