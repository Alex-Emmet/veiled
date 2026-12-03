package net.methanium.veiled.infrastructure.world.storage;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;

/** Persistence barriers fail explicitly when the filesystem cannot provide them. */
public final class DurableFiles {
    private DurableFiles() {}

    public static void createDirectories(Path directory) throws IOException {
        if (Files.isDirectory(directory)) return;
        Path parent = directory.toAbsolutePath().getParent();
        if (parent != null) createDirectories(parent);
        Files.createDirectories(directory);
        forceDirectory(directory);
        if (parent != null) forceDirectory(parent);
    }

    public static void forceFile(Path path) throws IOException {
        try (var channel = FileChannel.open(path, StandardOpenOption.WRITE)) { channel.force(true); }
    }

    public static void forceDirectory(Path path) throws IOException {
        try (var channel = FileChannel.open(path, StandardOpenOption.READ)) { channel.force(true); }
    }

    public static void forceFileMove(Path present, Path absent) throws IOException {
        forceFile(present);
        forceDirectory(present.getParent());
        forceDirectory(absent.getParent());
    }

    public static void replace(Path temporary, Path target) throws IOException {
        forceFile(temporary);
        try {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
        forceDirectory(target.getParent());
    }

    public static void quarantine(Path source, Path destination) throws IOException {
        try {
            Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            if (!Files.notExists(destination, LinkOption.NOFOLLOW_LINKS)) {
                Files.readAttributes(destination, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                forceDirectory(destination.getParent());
                forceDirectory(source.getParent());
            }
            return;
        }
        if (!Files.notExists(destination, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Recovery destination is present or cannot be checked: " + destination);
        }
        createDirectories(destination.getParent());
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
            Files.move(source, destination);
        }
        forceDirectory(destination.getParent());
        forceDirectory(source.getParent());
    }

    public static void writeUtf8(Path target, String text) throws IOException {
        createDirectories(target.getParent());
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temporary, text, java.nio.charset.StandardCharsets.UTF_8);
        replace(temporary, target);
    }

    public static void forceTree(Path root) throws IOException {
        forceTree(root, new IoCancellation());
    }

    public static void forceTree(Path root, IoCancellation cancellation) throws IOException {
        cancellation.check();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attributes) {
                cancellation.check();
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) throws IOException {
                cancellation.check();
                if (!attributes.isRegularFile()) throw new IOException("Cannot force non-regular file " + path);
                forceFile(path);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult postVisitDirectory(Path path, IOException failure) throws IOException {
                if (failure != null) throw failure;
                cancellation.check();
                forceDirectory(path);
                return FileVisitResult.CONTINUE;
            }
        });
        cancellation.check();
    }
}
