package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

final class PrimaryLobbyFiles {
    private PrimaryLobbyFiles() {}

    static boolean exists(Path path) {
        return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
    }

    static void checkDirectories(Path path) throws IOException {
        Path parent = path.getParent();
        if (parent != null) checkDirectories(parent);
        if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS)
                && !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Unsafe primary lobby directory " + path);
        }
    }

    static void checkFile(Path path) throws IOException {
        checkDirectories(path.getParent());
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Unsafe primary lobby file " + path);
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
        checkDirectories(target.getParent());
        if (exists(target)) checkFile(target);
        Path temporary = Files.createTempFile(target.getParent(), ".lobby-", ".tmp");
        try {
            Files.writeString(temporary, content, StandardOpenOption.WRITE);
            DurableFiles.forceFile(temporary);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            DurableFiles.forceDirectory(target.getParent());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static boolean isDigest(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    static String digest(byte[] bytes) {
        return HexFormat.of().formatHex(sha256().digest(bytes));
    }

    static String treeDigest(Path root) throws IOException {
        return treeDigest(root, new IoCancellation());
    }

    static String treeDigest(Path root, IoCancellation cancellation) throws IOException {
        cancellation.check();
        checkDirectories(root);
        if (!exists(root)) return null;

        var entries = new java.util.ArrayList<Path>();
        try (var paths = Files.walk(root)) {
            var iterator = paths.iterator();
            while (iterator.hasNext()) {
                cancellation.check();
                entries.add(iterator.next());
            }
        }
        cancellation.check();
        entries.sort(java.util.Comparator.naturalOrder());
        var digest = sha256();
        byte[] buffer = new byte[64 * 1024];
        for (Path path : entries) {
            cancellation.check();
            byte[] name = root.relativize(path).toString().getBytes(StandardCharsets.UTF_8);
            digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(name.length).array());
            digest.update(name);
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                digest.update((byte) 0);
                continue;
            }
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Unsafe primary lobby snapshot entry " + path);
            }
            digest.update((byte) 1);
            digest.update(ByteBuffer.allocate(Long.BYTES).putLong(Files.size(path)).array());
            try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                for (int size; (size = stream.read(buffer)) != -1;) {
                    cancellation.check();
                    digest.update(buffer, 0, size);
                }
            }
        }
        cancellation.check();
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
