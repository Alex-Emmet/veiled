package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;

import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.hosting.catalogue.archive.SortedPathInventory;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Comparator;
import java.util.HexFormat;

final class PrimaryLobbyFiles {
    private PrimaryLobbyFiles() {}

    static boolean exists(Path path) {
        return !Files.notExists(path, LinkOption.NOFOLLOW_LINKS);
    }

    static void checkDirectories(Path path) throws IOException {
        Path parent = path.getParent();
        if (parent != null) checkDirectories(parent);
        try {
            if (!Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isDirectory()) {
                throw new PrimaryLobbyInstaller.IdentityException("Unsafe primary lobby directory " + path);
            }
        } catch (NoSuchFileException absent) {
            // Staging may create this directory later.
        }
    }

    static void checkFile(Path path) throws IOException {
        checkDirectories(path.getParent());
        if (!Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile()) {
            throw new PrimaryLobbyInstaller.IdentityException("Unsafe primary lobby file " + path);
        }
    }

    static void mkdir(Path path) throws IOException {
        checkDirectories(path);
        DurableFiles.createDirectories(path);
    }

    static void move(Path source, Path target) throws IOException {
        checkDirectories(source);
        checkDirectories(target.getParent());
        if (exists(target)) throw new IOException("Primary lobby transaction target already exists " + target);
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        DurableFiles.forceDirectory(source.getParent());
        if (!source.getParent().equals(target.getParent())) DurableFiles.forceDirectory(target.getParent());
    }

    static void write(Path target, String content) throws IOException {
        write(target, content, name -> {});
    }

    static void write(Path target, String content, PrimaryLobbyInstaller.Checkpoint checkpoint) throws IOException {
        checkDirectories(target.getParent());
        if (exists(target)) checkFile(target);
        Path slot = MetadataWriteSlots.slot(target);
        Path temporary = slot == null
            ? Files.createTempFile(target.getParent(), ".lobby-", ".tmp")
            : Files.createFile(slot);
        try {
            Files.writeString(temporary, content, StandardOpenOption.WRITE);
            DurableFiles.forceFile(temporary);
            checkpoint.reached("metadata-" + target.getFileName() + "-staged");
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            DurableFiles.forceDirectory(target.getParent());
        } catch (IOException failure) {
            try {
                checkFile(target);
                byte[] candidate = content.getBytes(StandardCharsets.UTF_8);
                try (var input = Files.newInputStream(target, LinkOption.NOFOLLOW_LINKS)) {
                    if (!java.util.Arrays.equals(candidate, input.readNBytes(candidate.length + 1))) throw failure;
                }
                DurableFiles.forceFile(target);
                DurableFiles.forceDirectory(target.getParent());
            } catch (IOException unresolved) {
                if (failure != unresolved) failure.addSuppressed(unresolved);
                throw failure;
            }
        } finally {
            try {
                if (slot == null) Files.deleteIfExists(temporary);
            } catch (IOException cleanup) {
                net.methanium.veiled.Veiled.LOGGER.warn("Could not remove staged primary lobby metadata {}", temporary, cleanup);
            }
        }
    }

    static boolean isDigest(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    static String digest(byte[] bytes) {
        return HexFormat.of().formatHex(PackageHashes.sha256Digest().digest(bytes));
    }

    static String treeDigest(Path root) throws IOException {
        return treeDigest(root, new IoCancellation());
    }

    static String treeDigest(Path root, IoCancellation cancellation) throws IOException {
        cancellation.check();
        checkDirectories(root);
        if (!exists(root)) return null;

        Path absolute = root.toAbsolutePath();
        var digest = PackageHashes.sha256Digest();
        byte[] buffer = new byte[64 * 1024];
        try (var inventory = new SortedPathInventory(Comparator.comparing(PrimaryLobbyFiles::uriPath), cancellation::check);
                var entries = orderedPaths(absolute, inventory, cancellation)) {
            for (String entry; (entry = entries.next()) != null;) {
                Path path = uriPath(entry);
                digestEntry(digest, absolute, path, buffer, cancellation);
            }
        }
        cancellation.check();
        return HexFormat.of().formatHex(digest.digest());
    }

    private static SortedPathInventory.Cursor orderedPaths(Path root, SortedPathInventory inventory,
            IoCancellation cancellation) throws IOException {
        FileTreeOps.visit(root, cancellation, path -> inventory.add(path.toUri().toASCIIString()));
        return inventory.finish();
    }

    private static Path uriPath(String name) { return Path.of(URI.create(name)); }

    private static void digestEntry(java.security.MessageDigest digest, Path root, Path path, byte[] buffer,
            IoCancellation cancellation) throws IOException {
        cancellation.check();
        byte[] name = root.relativize(path).toString().getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(name.length).array());
        digest.update(name);
        var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (attributes.isDirectory()) {
            digest.update((byte) 0);
            return;
        }
        if (!attributes.isRegularFile()) throw new IOException("Unsafe primary lobby snapshot entry " + path);

        digest.update((byte) 1);
        digest.update(ByteBuffer.allocate(Long.BYTES).putLong(attributes.size()).array());
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            for (int size; (size = stream.read(buffer)) != -1;) {
                cancellation.check();
                digest.update(buffer, 0, size);
            }
        }
    }
}
