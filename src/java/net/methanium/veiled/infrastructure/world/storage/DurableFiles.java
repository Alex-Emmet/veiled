package net.methanium.veiled.infrastructure.world.storage;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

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
        if (!Files.exists(source)) {
            if (Files.exists(destination)) {
                forceDirectory(destination.getParent());
                forceDirectory(source.getParent());
            }
            return;
        }
        if (Files.exists(destination)) throw new IOException("Recovery destination already exists: " + destination);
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
        java.util.List<Path> ordered = new java.util.ArrayList<>();
        try (var paths = Files.walk(root)) {
            var entries = paths.iterator();
            while (entries.hasNext()) {
                cancellation.check();
                ordered.add(entries.next());
            }
        }
        cancellation.check();
        ordered.sort(java.util.Comparator.reverseOrder());
        for (Path path : ordered) {
            cancellation.check();
            if (Files.isDirectory(path)) forceDirectory(path);
            else forceFile(path);
        }
        cancellation.check();
    }
}
