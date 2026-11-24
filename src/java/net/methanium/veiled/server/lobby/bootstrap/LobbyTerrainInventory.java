package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.StorageBudget;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.hosting.catalogue.archive.SortedPathInventory;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

final class LobbyTerrainInventory implements LobbyCopyInventory, AutoCloseable {
    private final UUID owner;
    private final UUID operation;
    private final LobbyReleaseIdentity identity;
    private final Path source;
    private final String prefix;
    private final List<LobbyRelease.Artifact> manifest;
    private final SortedPathInventory directories;
    private final IoCancellation cancellation;
    private long directoryCount, fileCount, bytes;

    static LobbyTerrainInventory open(UUID owner, UUID operation, VerifiedLobbyBundle bundle, Path source,
            IoCancellation cancellation) throws IOException {
        var inventory = new LobbyTerrainInventory(owner, operation, bundle, source, cancellation);
        try {
            inventory.inventorySource();
            return inventory;
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(inventory, failure);
            throw failure;
        }
    }

    private LobbyTerrainInventory(UUID owner, UUID operation, VerifiedLobbyBundle bundle, Path source,
            IoCancellation cancellation) throws IOException {
        this.owner = owner;
        this.operation = operation;
        this.identity = bundle.identity();
        this.source = source;
        this.prefix = PackagePaths.relative(bundle.worldRoot(), source) + "/";
        this.cancellation = cancellation;
        this.manifest = orderedArtifacts(bundle.release().artifacts(), cancellation);
        this.directories = new SortedPathInventory(Comparator.naturalOrder(), cancellation::check);
    }

    private static List<LobbyRelease.Artifact> orderedArtifacts(List<LobbyRelease.Artifact> artifacts, IoCancellation cancellation) {
        for (int i = 1; i < artifacts.size(); i++) {
            cancellation.check();
            if (artifacts.get(i - 1).path().compareTo(artifacts.get(i).path()) > 0)
                return artifacts.stream().sorted(Comparator.comparing(LobbyRelease.Artifact::path)).toList();
        }
        return artifacts;
    }

    private void inventorySource() throws IOException {
        try (var folded = new SortedPathInventory(String.CASE_INSENSITIVE_ORDER, cancellation::check)) {
            for (String name : PrimaryLobbyJournalStore.DIRECTORIES) {
                cancellation.check();
                directories.add(name);
                folded.add(name);
                directoryCount++;
                Path directory = source.resolve(name);
                PrimaryLobbyFiles.checkDirectories(directory);
                if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) continue;
                FileTreeOps.visit(directory, cancellation, path -> {
                    if (path.equals(directory)) return;
                    String relative = PackagePaths.relative(source, path);
                    folded.add(relative);
                    if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                        directories.add(relative);
                        directoryCount++;
                        return;
                    }
                    PrimaryLobbyFiles.checkFile(path);
                    var expected = lookup(relative);
                    if (expected == null || expected.length() != Files.size(path))
                        throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_INVALID,
                            "Terrain differs from the sealed inventory: " + path, null);
                    fileCount++;
                });
            }
            try (var verified = folded.finish(); var rows = rows()) {
                long found = 0;
                bytes = StorageBudget.RESERVE_BYTES;
                for (LobbyCopyPlan.File file; (file = rows.nextFile()) != null;) {
                    found++;
                    bytes = Math.addExact(bytes, file.length());
                }
                if (found != fileCount)
                    throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_MISSING,
                        "Terrain files are missing from the retained bundle: " + source, null);
            }
        } catch (ArithmeticException overflow) {
            throw new IOException("Lobby copy storage budget overflow", overflow);
        }
    }

    private LobbyRelease.Artifact lookup(String name) {
        String key = prefix + name;
        int low = 0, high = manifest.size();
        while (low < high) {
            int middle = low + (high - low) / 2;
            var row = manifest.get(middle);
            int order = row.path().compareTo(key);
            if (order == 0) return row;
            if (order < 0) low = middle + 1;
            else high = middle;
        }
        return null;
    }

    @Override public UUID saveOwnerId() { return owner; }
    @Override public UUID operationId() { return operation; }
    @Override public LobbyReleaseIdentity identity() { return identity; }

    @Override public Rows rows() throws IOException {
        var names = directories.finish();
        var files = manifest.iterator();
        return new Rows() {
            @Override public String nextDirectory() throws IOException { return names.next(); }

            @Override public LobbyCopyPlan.File nextFile() {
                while (files.hasNext()) {
                    cancellation.check();
                    var file = files.next();
                    if (!file.path().startsWith(prefix)) continue;
                    String relative = file.path().substring(prefix.length());
                    if (terrainPath(relative)) return new LobbyCopyPlan.File(relative, file.length(), file.sha256());
                }
                return null;
            }

            @Override public void close() throws IOException { names.close(); }
        };
    }

    void requireSpace(Path storage) throws IOException {
        StorageBudget.require(Files.getFileStore(storage).getUsableSpace(), bytes);
    }

    void verifyCopy(Path staging, boolean complete) throws IOException {
        PrimaryLobbyFiles.checkDirectories(staging);
        if (!complete && Files.notExists(staging, LinkOption.NOFOLLOW_LINKS)) return;

        try (var copiedDirectories = new SortedPathInventory(Comparator.naturalOrder(), cancellation::check)) {
            var copy = new CopyCheck(staging, complete, copiedDirectories);
            FileTreeOps.visit(staging, cancellation, copy::visit);
            verifyDirectories(staging, copiedDirectories, complete);
            if (complete && copy.files != fileCount)
                throw new PrimaryLobbyInstaller.IdentityException("Incomplete lobby copy " + staging);
        }
    }

    private void verifyDirectories(Path staging, SortedPathInventory copied, boolean complete) throws IOException {
        try (var actual = copied.finish(); var expected = directories.finish()) {
            long found = 0;
            String allowed = expected.next();
            for (String name; (name = actual.next()) != null;) {
                cancellation.check();
                while (allowed != null && allowed.compareTo(name) < 0) allowed = expected.next();
                if (!name.equals(allowed))
                    throw new PrimaryLobbyInstaller.IdentityException("Undeclared lobby copy directory " + staging.resolve(name));
                found++;
                allowed = expected.next();
            }
            if (complete && found != directoryCount)
                throw new PrimaryLobbyInstaller.IdentityException("Incomplete lobby copy directories " + staging);
        }
    }

    private final class CopyCheck {
        private final Path staging;
        private final boolean complete;
        private final SortedPathInventory copiedDirectories;
        private long files;

        private CopyCheck(Path staging, boolean complete, SortedPathInventory copiedDirectories) {
            this.staging = staging;
            this.complete = complete;
            this.copiedDirectories = copiedDirectories;
        }

        private void visit(Path path) throws IOException {
            if (path.equals(staging)) return;

            String name = LobbyCopyPlan.copyPath(staging, path);
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                copiedDirectories.add(name);
                return;
            }
            var expected = terrainPath(name) ? lookup(name) : null;
            if (expected == null) throw new PrimaryLobbyInstaller.IdentityException("Undeclared lobby copy file " + path);
            PrimaryLobbyFiles.checkFile(path);
            long length = Files.size(path);
            boolean owned = length == expected.length()
                ? expected.sha256().equals(LobbyCopyPlan.digest(path, cancellation))
                : !complete && length < expected.length()
                    && LobbyCopyPlan.isPrefix(path, PackagePaths.resolve(source, name), length, cancellation);
            if (!owned) throw new PrimaryLobbyInstaller.IdentityException("Changed lobby copy path " + path);
            files++;
        }
    }

    private static boolean terrainPath(String path) {
        int slash = path.indexOf('/');
        return slash >= 0 && PrimaryLobbyJournalStore.DIRECTORIES.contains(path.substring(0, slash));
    }

    @Override public void close() throws IOException { directories.close(); }
}
