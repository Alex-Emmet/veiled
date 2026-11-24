package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.StorageBudget;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

record LobbyCopyPlan(UUID saveOwnerId, UUID operationId, LobbyReleaseIdentity identity,
        List<String> directories, List<File> files) implements LobbyCopyInventory {
    record File(String path, long length, String sha256) {
        File {
            PackagePaths.requireCanonical(path);
            PackagePaths.requireHash(sha256);
            if (length < 0) throw new IllegalArgumentException("Invalid lobby copy length");
        }
    }

    LobbyCopyPlan {
        Objects.requireNonNull(saveOwnerId, "Missing copy plan save owner");
        Objects.requireNonNull(operationId, "Missing copy plan operation");
        Objects.requireNonNull(identity, "Missing copy plan release identity");
        directories = List.copyOf(directories);
        files = List.copyOf(files);
        var names = new HashSet<String>();
        var directoryNames = new HashSet<>(directories);
        for (String path : directories) {
            PackagePaths.requireCanonical(path);
            if (!names.add(path.toLowerCase(Locale.ROOT)) || !hasParent(path, directoryNames)) {
                throw new IllegalArgumentException("Invalid lobby copy directory " + path);
            }
        }
        for (File file : files) {
            if (!names.add(file.path().toLowerCase(Locale.ROOT)) || !hasParent(file.path(), directoryNames)) {
                throw new IllegalArgumentException("Invalid lobby copy file " + file.path());
            }
        }
    }

    private static boolean hasParent(String path, java.util.Set<String> directories) {
        int slash = path.lastIndexOf('/');
        return slash < 0 || directories.contains(path.substring(0, slash));
    }

    @Override public Rows rows() {
        var directoryRows = directories.iterator();
        var fileRows = files.iterator();
        return new Rows() {
            @Override public String nextDirectory() { return directoryRows.hasNext() ? directoryRows.next() : null; }
            @Override public File nextFile() { return fileRows.hasNext() ? fileRows.next() : null; }
            @Override public void close() {}
        };
    }

    void requireSpace(Path storage) throws IOException {
        long bytes = StorageBudget.RESERVE_BYTES;
        try {
            for (File file : files) bytes = Math.addExact(bytes, file.length());
        } catch (ArithmeticException overflow) {
            throw new IOException("Lobby copy storage budget overflow", overflow);
        }
        StorageBudget.require(Files.getFileStore(storage).getUsableSpace(), bytes);
    }

    static void copyFile(Path source, Path destination, IoCancellation cancellation) throws IOException {
        cancellation.check();
        InputStream input;
        try {
            PrimaryLobbyFiles.checkFile(source);
            input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException missing) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_MISSING,
                "Declared lobby copy source is missing: " + source, missing);
        }
        try (input; var output = Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            var checkedInput = new net.methanium.veiled.infrastructure.world.storage.CancellationInputStream(input, cancellation::check);
            checkedInput.transferTo(output);
        }
    }

    void requirePartial(Path staging, Path source, IoCancellation cancellation) throws IOException {
        requirePartial(staging, path -> PackagePaths.resolve(source, path), cancellation, ignored -> true);
    }

    @FunctionalInterface
    interface SourceCheck {
        boolean valid(File file) throws IOException;
    }

    void requirePartial(Path staging, java.util.function.Function<String, Path> source, IoCancellation cancellation,
            SourceCheck sourceCheck) throws IOException {
        verify(staging, source, cancellation, sourceCheck, false);
    }

    void requireComplete(Path staging, IoCancellation cancellation) throws IOException {
        verify(staging, ignored -> null, cancellation, ignored -> false, true);
    }

    private void verify(Path staging, java.util.function.Function<String, Path> source, IoCancellation cancellation,
            SourceCheck sourceCheck, boolean complete) throws IOException {
        PrimaryLobbyFiles.checkDirectories(staging);
        if (Files.notExists(staging, LinkOption.NOFOLLOW_LINKS)) {
            if (complete) throw new PrimaryLobbyInstaller.IdentityException("Missing lobby copy " + staging);
            return;
        }

        var allowedDirectories = new HashSet<>(directories);
        var allowedFiles = new HashMap<String, File>();
        for (File file : files) allowedFiles.put(file.path(), file);
        FileTreeOps.visit(staging, cancellation, path -> {
            if (path.equals(staging)) return;

            String name = copyPath(staging, path);
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && allowedDirectories.remove(name)) return;

            var file = allowedFiles.remove(name);
            if (file == null) throw new PrimaryLobbyInstaller.IdentityException("Undeclared lobby copy path " + path);
            PrimaryLobbyFiles.checkFile(path);
            long length = Files.size(path);
            boolean owned = length == file.length()
                ? file.sha256().equals(digest(path, cancellation))
                : length < file.length() && sourceCheck.valid(file) && isPrefix(path, source.apply(name), length, cancellation);
            if (!owned) throw new PrimaryLobbyInstaller.IdentityException("Changed lobby copy path " + path);
        });
        if (complete && (!allowedDirectories.isEmpty() || !allowedFiles.isEmpty())) {
            throw new PrimaryLobbyInstaller.IdentityException("Incomplete lobby copy " + staging);
        }
    }

    static String copyPath(Path staging, Path path) throws IOException {
        try {
            return PackagePaths.relative(staging, path);
        } catch (IllegalArgumentException invalid) {
            throw new PrimaryLobbyInstaller.IdentityException("Undeclared lobby copy path " + path, invalid);
        }
    }

    static String digest(Path path, IoCancellation cancellation) throws IOException {
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            return PackageHashes.inspect(input, cancellation::check).sha256();
        }
    }

    static boolean isPrefix(Path partial, Path source, long length, IoCancellation cancellation) throws IOException {
        PrimaryLobbyFiles.checkFile(source);
        try (var actual = Files.newInputStream(partial, LinkOption.NOFOLLOW_LINKS);
                var expected = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            for (long remaining = length; remaining > 0;) {
                cancellation.check();
                int size = (int) Math.min(remaining, 64 * 1024);
                byte[] first = actual.readNBytes(size);
                byte[] second = expected.readNBytes(size);
                if (first.length != size || !Arrays.equals(first, second)) return false;
                remaining -= size;
            }
        }
        return true;
    }
}
