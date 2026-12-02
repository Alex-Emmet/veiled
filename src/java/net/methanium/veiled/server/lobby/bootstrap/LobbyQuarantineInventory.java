package net.methanium.veiled.server.lobby.bootstrap;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.archive.SortedPathInventory;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

final class LobbyQuarantineInventory {
    static final String FILE = "quarantine-inventory.bin";
    private static final int FORMAT = 0x564C5101;

    record Seal(long rows, String sha256) {
        Seal {
            if (rows < 0 || !PrimaryLobbyFiles.isDigest(sha256)) throw new IllegalArgumentException("Invalid quarantine inventory seal");
        }
    }

    record Entry(String path, boolean directory, long length, String sha256) {
        Entry {
            PackagePaths.requireCanonical(path);
            if (directory ? length != 0 || sha256 != null : length < 0 || !PrimaryLobbyFiles.isDigest(sha256)) {
                throw new IllegalArgumentException("Invalid quarantine inventory entry");
            }
        }
    }

    private LobbyQuarantineInventory() {}

    static Seal capture(Path file, Path root, List<Path> trees, IoCancellation cancellation) throws IOException {
        try (var inventory = paths(root, trees, cancellation); var names = inventory.finish()) {
            return publish(file, () -> {
                String name = names.next();
                return name == null ? null : inspect(root, name, cancellation);
            }, cancellation);
        }
    }

    static Seal migrate(Path file, List<Entry> legacy, IoCancellation cancellation) throws IOException {
        var sorted = legacy.stream().sorted(Comparator.comparing(Entry::path)).iterator();
        return publish(file, () -> sorted.hasNext() ? sorted.next() : null, cancellation);
    }

    @FunctionalInterface
    private interface Source {
        Entry next() throws IOException;
    }

    private static Seal publish(Path file, Source source, IoCancellation cancellation) throws IOException {
        PrimaryLobbyFiles.checkDirectories(file.getParent());
        MetadataWriteSlots.reconcile(file);
        Path slot = MetadataWriteSlots.slot(file);
        Path temporary = slot == null ? Files.createTempFile(file.getParent(), ".inventory-", ".tmp") : Files.createFile(slot);
        try (var scratch = PackageScratch.track(file.getParent())) {
            var digest = PackageHashes.sha256Digest();
            long rows = 0;
            try (var output = new DataOutputStream(new DigestOutputStream(new BufferedOutputStream(
                    scratch.open(temporary, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)), digest))) {
                output.writeInt(FORMAT);
                String previous = null;
                for (Entry entry; (entry = source.next()) != null;) {
                    cancellation.check();
                    requireOrder(file, previous, entry.path());
                    output.writeUTF(entry.path());
                    output.writeByte(entry.directory() ? 0 : 1);
                    if (!entry.directory()) {
                        output.writeLong(entry.length());
                        output.writeUTF(entry.sha256());
                    }
                    previous = entry.path();
                    rows = Math.incrementExact(rows);
                }
            }
            if (PrimaryLobbyFiles.exists(file)) {
                PrimaryLobbyFiles.checkFile(file);
                if (Files.mismatch(file, temporary) != -1) throw invalid(file);
                DurableFiles.forceFile(file);
            } else {
                DurableFiles.forceFile(temporary);
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
            }
            DurableFiles.forceDirectory(file.getParent());
            return new Seal(rows, HexFormat.of().formatHex(digest.digest()));
        } finally {
            if (Files.deleteIfExists(temporary)) DurableFiles.forceDirectory(temporary.getParent());
        }
    }

    static void verify(Path file, Seal seal, Path root, String payload, boolean complete, IoCancellation cancellation)
            throws IOException {
        PrimaryLobbyFiles.checkFile(file);
        Path tree = payload == null ? root : root.resolve(payload);
        var digest = PackageHashes.sha256Digest();
        try (var inventory = paths(root, List.of(tree), cancellation); var names = inventory.finish();
                var input = new DataInputStream(new DigestInputStream(new BufferedInputStream(
                    Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)), digest))) {
            if (input.readInt() != FORMAT) throw invalid(file);
            String previous = null;
            String actual = names.next();
            for (long row = 0; row < seal.rows(); row++) {
                cancellation.check();
                Entry expected = read(file, input);
                requireOrder(file, previous, expected.path());
                previous = expected.path();
                if (payload != null && !expected.path().equals(payload) && !expected.path().startsWith(payload + "/")) continue;

                int order = actual == null ? 1 : actual.compareTo(expected.path());
                if (order < 0 || complete && order != 0) throw invalid(tree);
                if (order == 0) {
                    if (!expected.equals(inspect(root, actual, cancellation))) throw invalid(root.resolve(actual));
                    actual = names.next();
                }
            }
            if (input.read() != -1 || !seal.sha256().equals(HexFormat.of().formatHex(digest.digest()))) throw invalid(file);
            if (actual != null) throw invalid(root.resolve(actual));
        }
    }

    static void deleteVerifiedTree(Path root, IoCancellation cancellation, PrimaryLobbyInstaller.Checkpoint checkpoint,
            String checkpointName) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) throws IOException {
                return remove(path);
            }

            @Override public FileVisitResult postVisitDirectory(Path path, IOException failure) throws IOException {
                if (failure != null) throw failure;
                return remove(path);
            }

            private FileVisitResult remove(Path path) throws IOException {
                cancellation.check();
                Files.delete(path);
                DurableFiles.forceDirectory(path.getParent());
                checkpoint.reached(checkpointName);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    static void retire(Path file) throws IOException {
        MetadataWriteSlots.reconcile(file);
        if (!PrimaryLobbyFiles.exists(file)) return;

        PrimaryLobbyFiles.checkFile(file);
        Files.delete(file);
        DurableFiles.forceDirectory(file.getParent());
    }

    private static SortedPathInventory paths(Path root, List<Path> trees, IoCancellation cancellation) throws IOException {
        var inventory = new SortedPathInventory(Comparator.naturalOrder(), cancellation::check);
        try {
            for (Path tree : trees) {
                PrimaryLobbyFiles.checkDirectories(tree);
                if (!PrimaryLobbyFiles.exists(tree)) continue;

                FileTreeOps.visit(tree, cancellation, path -> {
                    if (!path.equals(root)) inventory.add(LobbyCopyPlan.copyPath(root, path));
                });
            }
            return inventory;
        } catch (IOException | RuntimeException | Error failure) {
            try { inventory.close(); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private static Entry inspect(Path root, String name, IoCancellation cancellation) throws IOException {
        Path path = PackagePaths.resolve(root, name);
        PrimaryLobbyFiles.checkDirectories(path.getParent());
        var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (attributes.isDirectory()) return new Entry(name, true, 0, null);
        if (!attributes.isRegularFile()) throw invalid(path);

        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            var content = PackageHashes.inspect(input, cancellation::check);
            if (attributes.size() != content.byteLength()) throw invalid(path);
            return new Entry(name, false, content.byteLength(), content.sha256());
        }
    }

    private static Entry read(Path file, DataInputStream input) throws IOException {
        String path = input.readUTF();
        try {
            return switch (input.readUnsignedByte()) {
                case 0 -> new Entry(path, true, 0, null);
                case 1 -> new Entry(path, false, input.readLong(), input.readUTF());
                default -> throw invalid(file);
            };
        } catch (IllegalArgumentException malformed) {
            throw new PrimaryLobbyInstaller.IdentityException("Invalid primary lobby quarantine inventory " + file, malformed);
        }
    }

    private static void requireOrder(Path file, String previous, String next) throws IOException {
        if (previous != null && previous.compareTo(next) >= 0) throw invalid(file);
    }

    private static IOException invalid(Path path) {
        return new PrimaryLobbyInstaller.IdentityException("Primary lobby quarantine inventory differs at " + path);
    }
}
