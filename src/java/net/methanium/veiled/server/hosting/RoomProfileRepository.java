package net.methanium.veiled.server.hosting;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

/** Stable profile identities. Migration records existing directories without moving their data. */
public final class RoomProfileRepository {
    public record Profile(UUID id, String directory, String displayName) {
        public Profile {
            Objects.requireNonNull(id);
            if (directory == null || !directory.matches("[a-zA-Z0-9_-]{1,128}")
                    || displayName == null || displayName.isBlank() || displayName.length() > 128)
                throw new IllegalArgumentException("Invalid room profile");
        }
    }
    private record Index(int schema, List<Profile> profiles) {}
    private final Path root;
    public RoomProfileRepository(Path root) { this.root = root.toAbsolutePath().normalize(); }

    public List<Profile> list() throws IOException {
        Files.createDirectories(root);
        try (var lock = lock(root.resolve(".index.lock"))) { return migrate(); }
    }
    public Profile create(UUID id, String name) throws IOException {
        Files.createDirectories(root);
        try (var lock = lock(root.resolve(".index.lock"))) {
            var profiles = new ArrayList<>(migrate());
            if(profiles.size()>=1024)throw new IOException("Profile count limit");
            if (profiles.stream().anyMatch(p -> p.id().equals(id))) throw new IOException("Profile already exists");
            var profile = new Profile(id, id.toString(), name);
            Files.createDirectory(path(profile));
            profiles.add(profile);
            write(profiles);
            return profile;
        }
    }
    public Profile rename(UUID id, String name) throws IOException {
        Files.createDirectories(root);
        try (var lock = lock(root.resolve(".index.lock"))) {
            var profiles = new ArrayList<>(migrate());
            for (int i = 0; i < profiles.size(); i++) {
                var old = profiles.get(i);
                if (old.id().equals(id)) {
                    var renamed = new Profile(old.id(), old.directory(), name);
                    profiles.set(i, renamed);
                    write(profiles);
                    return renamed;
                }
            }
            throw new IOException("Room profile not found");
        }
    }
    public Path path(Profile profile) throws IOException {
        Path path = root.resolve(profile.directory()).normalize();
        if (!path.getParent().equals(root) || Files.isSymbolicLink(root) || Files.isSymbolicLink(path))
            throw new IOException("Unsafe profile path");
        return path;
    }
    public java.io.Closeable acquire(Profile profile) throws IOException { return lock(path(profile).resolve(".profile.lock")); }

    private List<Profile> migrate() throws IOException {
        Path index = root.resolve("profiles.json");
        var profiles = new ArrayList<Profile>();
        if (Files.exists(index)) {
            var object = StrictJson.read(index, 1024 * 1024);
            if (!object.keySet().equals(Set.of("schema", "profiles"))) throw new IOException("Invalid profile index");
            var loaded = StrictJson.decode(object, Index.class);
            if (loaded.schema() != 1 || loaded.profiles() == null || loaded.profiles().size() > 1024) throw new IOException("Invalid profile index");
            profiles.addAll(loaded.profiles());
        }
        var ids = new HashSet<UUID>();
        var paths = new HashSet<String>();
        for (var profile : profiles) {
            path(profile);
            if (!ids.add(profile.id()) || !paths.add(profile.directory())) throw new IOException("Duplicate profile identity");
        }
        boolean changed = !Files.exists(index);
        try (var directories = Files.list(root)) {
            for (var directory : directories.sorted().toList()) {
                String name = directory.getFileName().toString();
                if (Files.isSymbolicLink(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                        || !Files.isRegularFile(directory.resolve("room.json"), LinkOption.NOFOLLOW_LINKS) || paths.contains(name)) continue;
                profiles.add(new Profile(UUID.randomUUID(), name, name));
                if(profiles.size()>1024)throw new IOException("Profile migration count limit");
                changed = true;
            }
        }
        if (changed) write(profiles);
        return List.copyOf(profiles);
    }
    private void write(List<Profile> profiles) throws IOException {
        Path index = root.resolve("profiles.json"), temporary = Files.createTempFile(root, ".profiles-", ".part");
        try {
            if (Files.exists(index)) {
                Files.copy(index, root.resolve("profiles.json.previous"), StandardCopyOption.REPLACE_EXISTING);
                DurableFiles.forceFile(root.resolve("profiles.json.previous"));
            }
            Files.writeString(temporary, StrictJson.GSON.toJson(new Index(1, profiles)));
            DurableFiles.forceFile(temporary);
            Files.move(temporary, index, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            DurableFiles.forceDirectory(root);
        } finally { Files.deleteIfExists(temporary); }
    }
    private static FileChannel lock(Path file) throws IOException {
        var channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (channel.tryLock() == null) throw new IOException("Room profile is in use");
            return channel;
        } catch (java.nio.channels.OverlappingFileLockException busy) {
            channel.close(); throw new IOException("Room profile is in use", busy);
        } catch (IOException | RuntimeException failure) { channel.close(); throw failure; }
    }
}
