package net.methanium.veiled.infrastructure.world.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.FileVisitResult;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.function.BooleanSupplier;

public final class FileTreeOps {
    @FunctionalInterface
    public interface Visitor {
        void visit(Path path) throws IOException;
    }

    public static void visit(Path root, IoCancellation cancellation, Visitor visitor) throws IOException {
        try (var paths = Files.walk(root)) {
            var entries = paths.iterator();
            while (entries.hasNext()) {
                cancellation.check();
                visitor.visit(entries.next());
            }
        } catch (java.io.UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    private FileTreeOps() {}

    public static void copyTree(Path source, Path target, BooleanSupplier cancelled) throws IOException {
        copyTree(source, target, cancelled,
            path -> Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE));
    }

    @FunctionalInterface
    public interface CopyOutput {
        OutputStream open(Path path) throws IOException;
    }

    public static void copyTree(Path source, Path target, BooleanSupplier cancelled, CopyOutput outputs) throws IOException {
        copyTree(source, target, new IoCancellation(cancelled), outputs);
    }

    public static void copyTree(Path source, Path target, IoCancellation cancellation) throws IOException {
        copyTree(source, target, cancellation,
            path -> Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE));
    }

    private static void copyTree(Path source, Path target, IoCancellation cancellation, CopyOutput outputs) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                cancellation.check();
                Files.createDirectories(target.resolve(source.relativize(directory)));
                cancellation.advance("copy", IoProgress.Unit.ENTRIES, 1);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                cancellation.check();
                if (!attributes.isRegularFile()) throw new IOException("Nonregular source file: " + file);
                Path destination = target.resolve(source.relativize(file));
                Files.createDirectories(destination.getParent());
                try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
                        var output = outputs.open(destination)) {
                    copyBytes(input, output, buffer, cancellation);
                }
                cancellation.advance("copy", IoProgress.Unit.ENTRIES, 1);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    public static void copyBytes(InputStream input, OutputStream output, byte[] buffer, IoCancellation cancellation)
            throws IOException {
        for (int count; (count = input.read(buffer)) != -1;) {
            cancellation.check();
            output.write(buffer, 0, count);
            cancellation.advance("copy", IoProgress.Unit.BYTES, count);
        }
    }

    public static void deleteTree(Path root) throws IOException {
        try {
            Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                if (failure != null) throw failure;
                Files.deleteIfExists(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    public static void quarantine(Path source, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target);
        }
    }
}
