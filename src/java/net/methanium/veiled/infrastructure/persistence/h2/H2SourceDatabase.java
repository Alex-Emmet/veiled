package net.methanium.veiled.infrastructure.persistence.h2;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.persistence.PathSourceRepository.Cell;

public final class H2SourceDatabase implements AutoCloseable {
    private static final String ENGINE_RESOURCE = "/veiled-persistence/h2-version.txt";
    private static final String AUTHORED_SCHEMA = "/veiled-persistence/source-v2.sql";
    private static final String SOURCE_SCHEMA = "/veiled-persistence/source-v1.sql";
    private static final String SOURCE_VALUES_V1 = "/veiled-persistence/source-values-v1.sql";
    private static final String PUBLICATION_SCHEMA = "/veiled-persistence/publication-v1.sql";
    private static final String RUNTIME_PREPARATION_SCHEMA = "/veiled-persistence/publication-v2.sql";
    private static final String OPTICAL_PUBLICATION_SCHEMA = "/veiled-persistence/publication-v3.sql";
    private static final String REVISION_AGE_SCHEMA = "/veiled-persistence/source-v4.sql";
    private static final String LINK_PREFERENCE_SCHEMA = "/veiled-persistence/source-v6.sql";
    static final int LINK_PREFERENCE_VERSION = 6;
    static final int SCHEMA_VERSION = LINK_PREFERENCE_VERSION;
    private static final Pattern COLUMN_SELECTIVITY =
        Pattern.compile("(?m)^(    \"[A-Z0-9_]+\" [A-Z0-9 (),']+) SELECTIVITY [0-9]+(?= NOT NULL|,?$)");
    private static final String METADATA_SQL = """
        CREATE TABLE veiled_schema (
            schema_version INT PRIMARY KEY CHECK (schema_version = 1),
            migration_digest BINARY(32) NOT NULL,
            schema_digest BINARY(32),
            engine_version VARCHAR(64) NOT NULL,
            cell_size INT NOT NULL
        )
        """;

    interface Task<T> {
        T run(Connection connection) throws SQLException;
    }

    interface BackupTask<T> {
        T run(Connection connection) throws SQLException, IOException;
    }

    private final int sourceSchemaVersion;
    private final Driver driver;
    private final String jdbcUrl;
    private final Connection keeper;
    private final FileChannel owner;
    private final Semaphore ordinary;
    private final Semaphore settlement = new Semaphore(1);
    private final H2PathSourceRepository repository;
    private final SourceRetentionService retention;
    private final H2PublicationRepository publications;
    private final NativeGenerationSchema.Identity nativeGeneration;
    private boolean closed;
    private boolean shutdownIssued;
    private boolean backingUp;
    private int active;
    private int fileActivities;

    public static H2SourceDatabase create(Path directory, int ordinaryConnections) throws IOException, SQLException {
        return create(directory, ordinaryConnections, SCHEMA_VERSION);
    }

    static H2SourceDatabase create(Path directory, int connections, int sourceSchema) throws IOException, SQLException {
        if (sourceSchema < 1 || sourceSchema > SCHEMA_VERSION) throw new IllegalArgumentException("Invalid bootstrap source schema");
        return new H2SourceDatabase(directory, connections, sourceSchema, false, null);
    }

    public static H2SourceDatabase open(Path directory, int ordinaryConnections) throws IOException, SQLException {
        return new H2SourceDatabase(directory, ordinaryConnections, 0, true, null);
    }

    static H2SourceDatabase openSelected(Path directory, int connections, NativeGenerationSchema.Identity expected)
            throws IOException, SQLException {
        return new H2SourceDatabase(directory, connections, 0, true, identity -> Objects.equals(identity, expected));
    }

    static H2SourceDatabase openForRestore(Path directory) throws IOException, SQLException {
        return new H2SourceDatabase(directory, 1, 0, false, null);
    }

    private H2SourceDatabase(Path directory, int ordinaryConnections, int createVersion, boolean recover,
            java.util.function.Predicate<NativeGenerationSchema.Identity> selected)
            throws IOException, SQLException {
        if (ordinaryConnections < 1) throw new IllegalArgumentException("At least one ordinary connection is required");
        boolean create = createVersion != 0;
        String engine = engineVersion();
        driver = pinnedDriver(engine);
        ordinary = new Semaphore(ordinaryConnections);
        Path root = databasePath(directory);
        Path marker = root.resolve(".veiled-h2-source");
        Path database = root.resolve("map-source.mv.db");
        if (create) {
            try (var entries = Files.list(root)) {
                if (entries.findAny().isPresent()) throw new IOException("Source database requires an empty directory");
            }
            owner = FileChannel.open(marker, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        } else {
            owner = FileChannel.open(marker, StandardOpenOption.READ, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        }
        String url = "jdbc:h2:file:" + root.resolve("map-source") + ";DB_CLOSE_ON_EXIT=FALSE";
        jdbcUrl = url + ";IFEXISTS=TRUE";

        Connection opened = null;
        try {
            if (owner.tryLock() == null) throw new IOException("Source database already has an owner");
            if (Files.isSymbolicLink(database)) throw new IOException("Source database file is a symbolic link");
            if (create) {
                if (Files.exists(database, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Source database already exists");
            } else {
                ByteBuffer contents = ByteBuffer.allocate(engine.length() + 1);
                while (contents.hasRemaining() && owner.read(contents) != -1) {}
                contents.flip();
                if (!engine.equals(StandardCharsets.US_ASCII.decode(contents).toString())) {
                    throw new IOException("Source database bootstrap is incomplete or belongs to another engine");
                }
                if (!Files.isRegularFile(database, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Source database file is missing");
            }
            opened = connect(create ? url : jdbcUrl);
            sourceSchemaVersion = configure(opened, createVersion, engine);
            nativeGeneration = NativeGenerationSchema.verifyIfPresent(opened, driver);
            if (selected != null && !selected.test(nativeGeneration))
                throw new IOException("Database migration identity differs from its selector");
            H2PhotographSchema.configure(opened, driver, create);
            NamedMapDrafts.configure(opened, driver, create);
            if (create) {
                var contents = StandardCharsets.US_ASCII.encode(engine);
                while (contents.hasRemaining()) owner.write(contents);
                owner.force(true);
            }
        } catch (IOException | SQLException | RuntimeException failure) {
            if (opened != null) closeAfterFailure(opened, failure);
            closeAfterFailure(owner, failure);
            if (failure instanceof OverlappingFileLockException) throw new IOException("Source database already has an owner", failure);
            throw failure;
        }

        keeper = opened;
        repository = new H2PathSourceRepository(this);
        retention = new SourceRetentionService(this);
        publications = new H2PublicationRepository(this, new PublicationFiles(root.resolve("publication-blobs")));
        try {
            if (recover) publications.photographs().recoverPending();
        } catch (IOException | SQLException | RuntimeException failure) {
            closeAfterFailure(this, failure);
            throw failure;
        }
    }

    public H2PathSourceRepository repository() { return repository; }
    public SourceRetentionService retention() { return retention; }
    public H2PublicationRepository publications() { return publications; }
    int sourceSchemaVersion() { return sourceSchemaVersion; }
    List<SourceTable> sourceTables() { return sourceSchemaVersion == 1 ? SourceTable.V1 : List.of(SourceTable.values()); }
    NativeGenerationSchema.Identity nativeGeneration() { return nativeGeneration; }

    synchronized FileActivity fileActivity() throws SQLException {
        if (closed) throw new SQLException("Source database is closed");
        fileActivities++;
        return new FileActivity();
    }

    final class FileActivity implements AutoCloseable {
        private boolean finished;

        @Override
        public void close() {
            synchronized (H2SourceDatabase.this) {
                if (finished) return;
                finished = true;
                fileActivities--;
                H2SourceDatabase.this.notifyAll();
            }
        }
    }

    <T> T backupBarrier(BackupTask<T> task) throws SQLException, IOException {
        synchronized (this) {
            if (closed || backingUp) throw new SQLException("Source database backup admission is unavailable");
            backingUp = true;
        }
        try {
            synchronized (this) {
                while (active > 0) wait();
            }
            try (var connection = connect(jdbcUrl)) {
                return task.run(connection);
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while draining database work for backup", failure);
        } finally {
            synchronized (this) {
                backingUp = false;
                notifyAll();
            }
        }
    }

    Connection acquire(boolean commit) throws SQLException {
        synchronized (this) {
            if (closed) throw new SQLException("Source database is closed");
            if (backingUp) throw new SQLException("Source database is preparing a backup");
            if (!(commit ? settlement : ordinary).tryAcquire()) throw new SQLException("Source database admission is full");
            active++;
        }
        try {
            return connect(jdbcUrl);
        } catch (SQLException | RuntimeException failure) {
            release(commit);
            throw failure;
        }
    }

    synchronized void release(boolean commit) {
        (commit ? settlement : ordinary).release();
        active--;
        notifyAll();
    }

    <T> T read(Task<T> task) throws SQLException {
        Connection connection = acquire(false);
        try (connection) {
            return task.run(connection);
        } finally {
            release(false);
        }
    }

    private Connection connect(String url) throws SQLException {
        var options = new Properties();
        options.setProperty("user", "sa");
        var connection = driver.connect(url, options);
        if (connection == null) throw new SQLException("H2 rejected its database URL");
        try {
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            return connection;
        } catch (SQLException failure) {
            closeAfterFailure(connection, failure);
            throw failure;
        }
    }

    Connection draftCheckpointIndex(Path directory) throws SQLException, IOException {
        return connect("jdbc:h2:file:" + databasePath(directory).resolve("delta")
            + ";DB_CLOSE_ON_EXIT=FALSE;CACHE_SIZE=1024");
    }

    private static Path databasePath(Path directory) throws IOException {
        Path root = directory.toRealPath();
        if (root.toString().chars().anyMatch(character -> ";\\\r\n\u0000".indexOf(character) >= 0)) {
            throw new IllegalArgumentException("Unsafe H2 database path");
        }
        return root;
    }

    private static String engineVersion() throws IOException {
        try (var resource = H2SourceDatabase.class.getResourceAsStream(ENGINE_RESOURCE)) {
            if (resource == null) throw new IOException("Missing pinned H2 version resource");
            return new String(resource.readAllBytes(), StandardCharsets.US_ASCII).strip();
        }
    }

    static void writeOwnerMarker(Path marker) throws IOException {
        Files.writeString(marker, engineVersion(), StandardCharsets.US_ASCII, StandardOpenOption.CREATE_NEW);
        try (var channel = FileChannel.open(marker, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private static Driver pinnedDriver(String engine) throws SQLException {
        try {
            var type = Class.forName("org.h2.Driver", false, H2SourceDatabase.class.getClassLoader()).asSubclass(Driver.class);
            var constants = Class.forName("org.h2.engine.Constants", true, type.getClassLoader());
            String version = (String) constants.getField("VERSION").get(null);
            if (!engine.equals(version)
                    || !Objects.equals(type.getProtectionDomain().getCodeSource(), constants.getProtectionDomain().getCodeSource())) {
                throw new SQLException("Source database requires H2 " + engine);
            }
            return type.getConstructor().newInstance();
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new SQLException("Pinned H2 engine is unavailable", failure);
        }
    }

    private static int configure(Connection connection, int createVersion, String engine) throws SQLException, IOException {
        var metadata = connection.getMetaData();
        if (!"H2".equals(metadata.getDatabaseProductName())
                || !metadata.getDatabaseProductVersion().startsWith(engine + " ")
                || !metadata.getDriverVersion().startsWith(engine + " ")) {
            throw new SQLException("Unexpected H2 driver or database version");
        }

        try (var statement = connection.createStatement()) {
            statement.execute("SET WRITE_DELAY 0");
            if (createVersion != 0) {
                var ddl = sourceSchema();
                statement.execute(ddl.getFirst());
                Jdbc.update(connection, "INSERT INTO veiled_schema VALUES (1, ?, NULL, ?, ?)", migrationDigest(1), engine, Cell.SIZE);
                for (int i = 1; i < ddl.size(); i++) statement.execute(ddl.get(i));
                upgradeSourceSchema(connection, 1, createVersion);
            }
        }

        int version = verifySourceSchema(connection, engine);

        var invalidHead = Jdbc.one(connection, """
            SELECT m.map_id FROM map_catalog m LEFT JOIN source_revision r
                ON r.map_id = m.map_id AND r.ordinal = m.draft_ordinal
            WHERE r.ordinal IS NULL OR NOT r.retained OR r.identity_high_water <> m.next_identity_order - 1
            FETCH FIRST ROW ONLY
            """, row -> row.getString(1));
        if (invalidHead != null) throw new SQLException("Invalid draft head for map " + invalidHead);
        return version;
    }

    private static int verifySourceSchema(Connection connection, String engine) throws SQLException, IOException {
        var versions = Jdbc.rows(connection, "SELECT schema_version FROM veiled_schema", row -> row.getInt(1));
        if (versions.size() != 1 || versions.getFirst() < 1 || versions.getFirst() > SCHEMA_VERSION) {
            throw new SQLException("Unknown H2 source schema version");
        }
        int version = versions.getFirst();
        byte[] expected = migrationDigest(version);
        boolean verified = Boolean.TRUE.equals(Jdbc.one(connection, "SELECT * FROM veiled_schema",
            row -> engine.equals(row.getString("engine_version")) && row.getInt("cell_size") == Cell.SIZE
                && MessageDigest.isEqual(expected, row.getBytes("migration_digest"))
                && MessageDigest.isEqual(schemaDigest(connection), row.getBytes("schema_digest"))));
        if (!verified) throw new SQLException("H2 source schema or engine does not match its completed bootstrap");
        return version;
    }

    private static byte[] migrationDigest(int version) throws IOException {
        var ddl = sourceSchema();
        if (version >= 2) ddl.addAll(authoredSchema());
        if (version >= 3) ddl.addAll(schemaResource(RUNTIME_PREPARATION_SCHEMA));
        if (version >= 4) ddl.addAll(schemaResource(REVISION_AGE_SCHEMA));
        if (version >= 5) ddl.addAll(schemaResource(OPTICAL_PUBLICATION_SCHEMA));
        if (version >= 6) ddl.addAll(schemaResource(LINK_PREFERENCE_SCHEMA));
        return hash(String.join(";\n", ddl) + "\nLink coverage tile shifts " + SourceLinkCells.partition());
    }

    private static List<String> authoredSchema() throws IOException {
        var ddl = new ArrayList<>(schemaResource(AUTHORED_SCHEMA));
        for (var table : SourceTable.values()) {
            if (!SourceTable.V1.contains(table)) ddl.addAll(table.schema());
        }
        return ddl;
    }

    static void upgradeSourceSchema(Connection connection, int from, int to) throws IOException, SQLException {
        // DDL commits implicitly. Run it only on a new database or an isolated successor generation.
        if (from == 1 && to >= 2) upgradeAuthoredSchema(connection);
        if (from < 3 && to >= 3) upgradePublicationSchema(connection);
        if (from < 4 && to >= 4) upgradeRevisionAgeSchema(connection);
        if (from < 5 && to >= 5) upgradeOpticalPublicationSchema(connection);
        if (from < 6 && to >= 6) upgradeLinkPreferenceSchema(connection);
        Jdbc.update(connection, "UPDATE veiled_schema SET schema_digest = ?", schemaDigest(connection));
    }

    private static void upgradeLinkPreferenceSchema(Connection connection) throws IOException, SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE veiled_schema DROP CONSTRAINT source_schema_version");
            Jdbc.update(connection, "UPDATE veiled_schema SET schema_version = 6, migration_digest = ?", migrationDigest(6));
            for (String ddl : schemaResource(LINK_PREFERENCE_SCHEMA)) statement.execute(ddl);
        }
    }

    private static void upgradeOpticalPublicationSchema(Connection connection) throws IOException, SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE publication_requirement DROP CONSTRAINT publication_requirement_kind");
            statement.execute("ALTER TABLE veiled_schema DROP CONSTRAINT source_schema_version");
            Jdbc.update(connection, "UPDATE veiled_schema SET schema_version = 5, migration_digest = ?", migrationDigest(5));
            for (String ddl : schemaResource(OPTICAL_PUBLICATION_SCHEMA)) statement.execute(ddl);
        }
    }

    private static void upgradeRevisionAgeSchema(Connection connection) throws IOException, SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE veiled_schema DROP CONSTRAINT source_schema_version");
            Jdbc.update(connection, "UPDATE veiled_schema SET schema_version = 4, migration_digest = ?", migrationDigest(4));
            for (String ddl : schemaResource(REVISION_AGE_SCHEMA)) statement.execute(ddl);
        }
    }

    private static void upgradeAuthoredSchema(Connection connection) throws IOException, SQLException {
        try (var statement = connection.createStatement()) {
            for (String table : List.of("VEILED_SCHEMA", "SOURCE_IDENTITY")) {
                var name = Jdbc.one(connection, """
                    SELECT constraint_name FROM information_schema.table_constraints
                    WHERE table_schema = 'PUBLIC' AND table_name = ? AND constraint_type = 'CHECK'
                    ORDER BY constraint_name
                    """, row -> row.getString(1), table);
                if (table.equals("SOURCE_IDENTITY")) {
                    name = Jdbc.one(connection, """
                        SELECT t.constraint_name FROM information_schema.table_constraints t
                        JOIN information_schema.check_constraints c USING (constraint_catalog, constraint_schema, constraint_name)
                        WHERE t.table_schema = 'PUBLIC' AND t.table_name = ? AND c.check_clause LIKE '%OBJECT_KIND%'
                        """, row -> row.getString(1), table);
                }
                if (name == null || !name.matches("[A-Z0-9_]+")) throw new SQLException("Missing predecessor check for " + table);
                statement.execute("ALTER TABLE " + table + " DROP CONSTRAINT " + name);
            }
            Jdbc.update(connection, "UPDATE veiled_schema SET schema_version = 2, migration_digest = ?", migrationDigest(2));
            for (String ddl : authoredSchema()) statement.execute(ddl);
        }
    }

    private static void upgradePublicationSchema(Connection connection) throws IOException, SQLException {
        var oldKindCheck = Jdbc.one(connection, """
            SELECT t.constraint_name FROM information_schema.table_constraints t
            JOIN information_schema.check_constraints c USING (constraint_catalog, constraint_schema, constraint_name)
            WHERE t.table_schema = 'PUBLIC' AND t.table_name = 'PUBLICATION_REQUIREMENT'
                AND c.check_clause LIKE '%ARTIFACT_KIND%'
            """, row -> row.getString(1));
        if (oldKindCheck == null || !oldKindCheck.matches("[A-Z0-9_]+")) {
            throw new SQLException("Missing predecessor publication kind check");
        }
        try (var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE publication_requirement DROP CONSTRAINT " + oldKindCheck);
            statement.execute("ALTER TABLE veiled_schema DROP CONSTRAINT source_schema_version");
            Jdbc.update(connection, "UPDATE veiled_schema SET schema_version = 3, migration_digest = ?", migrationDigest(3));
            for (String ddl : schemaResource(RUNTIME_PREPARATION_SCHEMA)) statement.execute(ddl);
        }
    }

    void verifyNativeMigrationSource() throws SQLException, IOException {
        var scope = H2SchemaFingerprint.Scope.PUBLIC;
        try (var reference = schemaReference(driver, sourceSchema().toArray(String[]::new))) {
            if (sourceSchemaVersion >= 2) upgradeAuthoredSchema(reference);
            if (sourceSchemaVersion >= 3) upgradePublicationSchema(reference);
            if (sourceSchemaVersion >= 4) upgradeRevisionAgeSchema(reference);
            if (sourceSchemaVersion >= 5) upgradeOpticalPublicationSchema(reference);
            if (sourceSchemaVersion >= 6) upgradeLinkPreferenceSchema(reference);
            var actual = read(connection -> H2SchemaFingerprint.read(connection, scope));
            if (!actual.matches(H2SchemaFingerprint.read(reference, scope)))
                throw new SQLException("Native migration predecessor differs from the registered source structure");
        }
    }

    private static java.util.List<String> sourceSchema() throws IOException {
        var ddl = new ArrayList<String>();
        ddl.add(METADATA_SQL.strip());
        ddl.addAll(schemaResource(SOURCE_SCHEMA));
        ddl.addAll(schemaResource(PUBLICATION_SCHEMA));
        ddl.addAll(schemaResource(SOURCE_VALUES_V1));
        return ddl;
    }

    private static List<String> schemaResource(String schema) throws IOException {
        try (var resource = H2SourceDatabase.class.getResourceAsStream(schema)) {
            if (resource == null) throw new IOException("Missing schema resource " + schema);
            return Arrays.stream(new String(resource.readAllBytes(), StandardCharsets.UTF_8).split(";"))
                .map(String::strip).filter(sql -> !sql.isEmpty()).toList();
        }
    }

    static Connection schemaReference(Driver driver, String... dependencies) throws SQLException {
        var options = new Properties();
        options.setProperty("user", "sa");
        var reference = driver.connect("jdbc:h2:mem:", options);
        try (var statement = reference.createStatement()) {
            for (String dependency : dependencies) statement.execute(dependency);
            return reference;
        } catch (SQLException | RuntimeException failure) {
            closeAfterFailure(reference, failure);
            throw failure;
        }
    }

    private static byte[] schemaDigest(Connection connection) throws SQLException {
        var commands = H2SchemaFingerprint.script(connection, H2SchemaFingerprint.Scope.PUBLIC);
        // H2 includes statistics from automatic ANALYZE in the schema script.
        return hash(commands.stream().filter(command -> !command.startsWith("--"))
            .map(command -> COLUMN_SELECTIVITY.matcher(command).replaceAll("$1")).sorted()
            .collect(Collectors.joining("\n")));
    }

    private static byte[] hash(String text) {
        return PackageHashes.sha256Digest().digest(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void closeAfterFailure(AutoCloseable resource, Throwable failure) {
        try {
            resource.close();
        } catch (Exception closeFailure) {
            failure.addSuppressed(closeFailure);
        }
    }

    @Override
    public synchronized void close() throws IOException, SQLException {
        closed = true;
        boolean interrupted = false;
        try {
            while (active > 0 || backingUp || fileActivities > 0) {
                try {
                    wait();
                } catch (InterruptedException failure) {
                    interrupted = true;
                }
            }

            if (!shutdownIssued && !keeper.isClosed()) {
                try (var statement = keeper.createStatement()) {
                    statement.execute("SHUTDOWN");
                    shutdownIssued = true;
                }
            }
            if (!keeper.isClosed()) keeper.close();
            if (owner.isOpen()) owner.close();
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
