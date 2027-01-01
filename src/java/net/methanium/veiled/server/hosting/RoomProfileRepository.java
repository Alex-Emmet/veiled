package net.methanium.veiled.server.hosting;

import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.persistence.h2.H2ProfileDatabase;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

public final class RoomProfileRepository {
    private static final int MAX_PROFILES = 1024;
    private static final Map<Path, ProfileLease> OPEN_PROFILES = new HashMap<>();
    private static final String SCHEMA = """
        CREATE TABLE room_profile (
            profile_id UUID PRIMARY KEY,
            directory VARCHAR(128) NOT NULL UNIQUE,
            display_name VARCHAR(128) NOT NULL,
            list_order INT NOT NULL UNIQUE CHECK (list_order BETWEEN 0 AND 1023)
        )
        """;

    public record Profile(UUID id, String directory, String displayName) {
        public Profile {
            Objects.requireNonNull(id);
            if (directory == null || !directory.matches("[a-zA-Z0-9_-]{1,128}")
                    || displayName == null || displayName.isBlank() || displayName.length() > 128) {
                throw new IllegalArgumentException("Invalid room profile");
            }
        }
    }

    private record Index(int schema, List<Profile> profiles) {}

    @FunctionalInterface
    private interface DatabaseOperation<T> {
        T run(H2ProfileDatabase database) throws IOException;
    }

    private final Path root;
    private final Path pendingCommit;
    private final Path lobbyFile;

    public RoomProfileRepository(Path root) {
        this.root = root.toAbsolutePath().normalize();
        pendingCommit = this.root.resolve(".room-profile-commit");
        lobbyFile = this.root.resolve("lobby.json");
    }

    public List<Profile> list() throws IOException {
        return run(database -> database.run(RoomProfileRepository::list));
    }

    public Optional<Profile> find(UUID id) throws IOException {
        return run(database -> database.run(connection -> Optional.ofNullable(find(connection, id))));
    }

    public Profile create(UUID id, String name) throws IOException {
        var profile = new Profile(id, id.toString(), name);
        return mutate(id, name, connection -> {
            if (find(connection, id) != null) throw new IOException("Profile already exists");
            int order;
            try (var statement = connection.createStatement();
                    var rows = statement.executeQuery("SELECT COALESCE(MAX(list_order), -1) + 1 FROM room_profile")) {
                rows.next();
                order = rows.getInt(1);
            }
            if (order >= MAX_PROFILES) throw new IOException("Profile count limit");
            Path directory = path(profile);
            if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Profile directory already exists");
                try (var entries = Files.list(directory)) {
                    if (entries.findAny().isPresent()) throw new IOException("Profile directory already exists");
                }
            }
            DurableFiles.createDirectories(directory);
            DurableFiles.forceDirectory(root);
            insert(connection, profile, order);
            return profile;
        });
    }

    /** The lobby in use, or the most recently saved room when no lobby was recorded. */
    public Optional<Profile> lobby() throws IOException {
        var profiles = list();
        if (Files.isRegularFile(lobbyFile, LinkOption.NOFOLLOW_LINKS)) {
            try {
                var recorded = UUID.fromString(StrictJson.read(lobbyFile, 1024).get("profileId").getAsString());
                var profile = profiles.stream().filter(value -> value.id().equals(recorded)).findFirst();
                if (profile.isPresent()) return profile;
            } catch (IOException | RuntimeException damaged) {
                Veiled.LOGGER.warn("The recorded lobby could not be read; using the latest saved room", damaged);
            }
        }

        Profile latest = null;
        FileTime saved = null;
        for (var profile : profiles) {
            Path room = path(profile).resolve("room.json");
            if (!Files.isRegularFile(room, LinkOption.NOFOLLOW_LINKS)) continue;
            var modified = Files.getLastModifiedTime(room, LinkOption.NOFOLLOW_LINKS);
            if (saved == null || modified.compareTo(saved) > 0) {
                latest = profile;
                saved = modified;
            }
        }
        return Optional.ofNullable(latest);
    }

    public void recordLobby(UUID id) throws IOException {
        var object = new com.google.gson.JsonObject();
        object.addProperty("profileId", id.toString());
        DurableFiles.writeUtf8(lobbyFile, StrictJson.GSON.toJson(object));
    }

    public Path path(Profile profile) throws IOException {
        Path path = root.resolve(profile.directory()).normalize();
        if (!path.getParent().equals(root) || Files.isSymbolicLink(root) || Files.isSymbolicLink(path)) {
            throw new IOException("Unsafe profile path");
        }
        return path;
    }

    public ProfileLease acquire(Profile profile) throws IOException {
        var file = path(profile).toRealPath().resolve(".profile.lock");
        synchronized (OPEN_PROFILES) {
            if (OPEN_PROFILES.containsKey(file)) throw new IOException("Room profile is in use");
            var lease = new ProfileLease(file, lock(file));
            OPEN_PROFILES.put(file, lease);
            return lease;
        }
    }

    public static final class ProfileLease implements Closeable {
        private final Path file;
        private final FileLock lock;
        private final CompletableFuture<Void> released = new CompletableFuture<>();

        private ProfileLease(Path file, FileLock lock) {
            this.file = file;
            this.lock = lock;
        }

        public CompletableFuture<Void> requestRelease() {
            synchronized (OPEN_PROFILES) {
                if (!released.isDone()) {
                    try {
                        lock.channel().close();
                        OPEN_PROFILES.remove(file, this);
                        released.complete(null);
                    } catch (IOException | RuntimeException failure) {
                        released.completeExceptionally(failure);
                    }
                }
                return released.copy();
            }
        }

        @Override public void close() throws IOException {
            ResourceCleanup.awaitIoRelease(requestRelease());
        }
    }

    private Profile mutate(UUID id, String name, H2ProfileDatabase.Task<Profile> operation) throws IOException {
        return run(database -> {
            reconcilePendingCommit(database);
            Profile result;
            try {
                result = database.run(connection -> {
                    Profile changed = operation.run(connection);
                    DurableFiles.writeUtf8(pendingCommit, id.toString());
                    return changed;
                });
            } catch (H2ProfileDatabase.UnknownCommitException failure) {
                try {
                    result = database.run(connection -> find(connection, id));
                } catch (IOException | RuntimeException readFailure) {
                    failure.addSuppressed(readFailure);
                    throw failure;
                }
                if (result == null || !result.displayName().equals(name)) {
                    try {
                        clearPendingCommit();
                    } catch (IOException cleanupFailure) {
                        failure.addSuppressed(cleanupFailure);
                    }
                    throw new IOException("Room profile change was not found after reconciliation: " + id, failure);
                }
                Veiled.LOGGER.warn("Reconciled room profile {} after an uncertain commit", id, failure);
            }
            try {
                clearPendingCommit();
            } catch (IOException cleanupFailure) {
                Veiled.LOGGER.warn("Room profile {} committed, but its commit marker could not be removed", id, cleanupFailure);
            }
            return result;
        });
    }

    private void reconcilePendingCommit(H2ProfileDatabase database) throws IOException {
        UUID id;
        try (var input = Files.newInputStream(pendingCommit, LinkOption.NOFOLLOW_LINKS)) {
            String identity = new String(input.readNBytes(37), StandardCharsets.US_ASCII);
            id = UUID.fromString(identity);
            if (!id.toString().equals(identity)) throw new IOException("Invalid room profile commit marker");
        } catch (NoSuchFileException absent) {
            return;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid room profile commit marker", invalid);
        }
        database.run(connection -> find(connection, id));
        clearPendingCommit();
    }

    private void clearPendingCommit() throws IOException {
        if (Files.deleteIfExists(pendingCommit)) DurableFiles.forceDirectory(root);
    }

    private <T> T run(DatabaseOperation<T> operation) throws IOException {
        if (Files.isSymbolicLink(root)) throw new IOException("Unsafe profile path");
        DurableFiles.createDirectories(root);
        boolean completed = false;
        T result = null;
        try (var channel = lock(root.resolve(".index.lock")).channel();
                var database = new H2ProfileDatabase(root, "room-profiles", SCHEMA, this::importLegacy)) {
            result = operation.run(database);
            completed = true;
        } catch (IOException | RuntimeException failure) {
            if (!completed) throw failure;
            Veiled.LOGGER.warn("Room profile database operation completed, but resource release failed", failure);
        }
        return result;
    }

    private Void importLegacy(Connection connection) throws IOException, SQLException {
        var profiles = readLegacy();
        for (int order = 0; order < profiles.size(); order++) insert(connection, profiles.get(order), order);
        if (!profiles.equals(list(connection))) throw new IOException("Room profile import differs from legacy index");
        return null;
    }

    private List<Profile> readLegacy() throws IOException {
        Path index = root.resolve("profiles.json");
        var profiles = new ArrayList<Profile>();
        if (Files.exists(index, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(index, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid profile index file");
            var object = StrictJson.read(index, 1024 * 1024);
            if (!object.keySet().equals(Set.of("schema", "profiles"))) throw new IOException("Invalid profile index");
            var loaded = StrictJson.decode(object, Index.class);
            if (loaded.schema() != 1 || loaded.profiles() == null || loaded.profiles().size() > MAX_PROFILES) {
                throw new IOException("Invalid profile index");
            }
            profiles.addAll(loaded.profiles());
        }

        var ids = new HashSet<UUID>();
        var paths = new HashSet<String>();
        for (var profile : profiles) {
            if (profile == null) throw new IOException("Invalid legacy profile");
            path(profile);
            if (!ids.add(profile.id()) || !paths.add(profile.directory())) throw new IOException("Duplicate profile identity");
        }

        var discovered = new TreeSet<String>();
        try (var directories = Files.list(root)) {
            var entries = directories.iterator();
            while (entries.hasNext()) {
                Path directory = entries.next();
                String name = directory.getFileName().toString();
                if (paths.contains(name) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                        || !Files.isRegularFile(directory.resolve("room.json"), LinkOption.NOFOLLOW_LINKS)) continue;
                discovered.add(name);
                if (profiles.size() + discovered.size() > MAX_PROFILES) throw new IOException("Profile migration count limit");
            }
        }
        for (String name : discovered) profiles.add(new Profile(UUID.randomUUID(), name, name));
        return profiles;
    }

    private static List<Profile> list(Connection connection) throws SQLException {
        var profiles = new ArrayList<Profile>();
        try (var statement = connection.createStatement();
                var rows = statement.executeQuery("SELECT * FROM room_profile ORDER BY list_order FETCH FIRST 1024 ROWS ONLY")) {
            while (rows.next()) profiles.add(read(rows));
        }
        return List.copyOf(profiles);
    }

    private static Profile find(Connection connection, UUID id) throws SQLException {
        try (var select = connection.prepareStatement("SELECT * FROM room_profile WHERE profile_id = ?")) {
            select.setObject(1, id);
            try (var rows = select.executeQuery()) {
                return rows.next() ? read(rows) : null;
            }
        }
    }

    private static Profile read(ResultSet rows) throws SQLException {
        return new Profile(rows.getObject("profile_id", UUID.class), rows.getString("directory"), rows.getString("display_name"));
    }

    private static void insert(Connection connection, Profile profile, int order) throws SQLException {
        try (var insert = connection.prepareStatement("INSERT INTO room_profile VALUES (?, ?, ?, ?)")) {
            insert.setObject(1, profile.id());
            insert.setString(2, profile.directory());
            insert.setString(3, profile.displayName());
            insert.setInt(4, order);
            insert.executeUpdate();
        }
    }

    private static FileLock lock(Path file) throws IOException {
        var channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try {
            var lock = channel.tryLock();
            if (lock == null) throw new IOException("Room profile is in use");
            return lock;
        } catch (IOException | RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(channel, failure);
            if (failure instanceof OverlappingFileLockException) throw new IOException("Room profile is in use", failure);
            throw failure;
        }
    }
}
