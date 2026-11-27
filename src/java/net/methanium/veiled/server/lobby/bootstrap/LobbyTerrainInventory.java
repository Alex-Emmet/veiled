package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.StorageBudget;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.hosting.catalogue.archive.SortedPathInventory;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventoryReader;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

final class LobbyTerrainInventory implements LobbyCopyInventory, AutoCloseable {
    private final UUID owner;
    private final UUID operation;
    private final LobbyReleaseIdentity identity;
    private final Path source;
    private final String prefix;
    private final VerifiedLobbyBundle bundle;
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
        this.bundle = bundle;
        this.directories = new SortedPathInventory(Comparator.naturalOrder(), cancellation::check);
    }

    private void inventorySource() throws IOException {
        try (var folded = new SortedPathInventory(String.CASE_INSENSITIVE_ORDER, cancellation::check);
                var observed = new SortedPathInventory(Comparator.naturalOrder(), cancellation::check)) {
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
                    observed.add(relative);
                    fileCount++;
                });
            }
            try (var verified = folded.finish(); var actual = observed.finish(); var rows = rows()) {
                long found = 0;
                bytes = StorageBudget.RESERVE_BYTES;
                for (LobbyCopyPlan.File file; (file = rows.nextFile()) != null;) {
                    String name = actual.next();
                    if (name == null || file.path().compareTo(name) < 0)
                        throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_MISSING,
                            "Terrain files are missing from the retained bundle: " + source, null);
                    if (!file.path().equals(name) || Files.size(PackagePaths.resolve(source, file.path())) != file.length())
                        throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_INVALID,
                            "Terrain differs from the sealed inventory: " + source, null);
                    found++;
                    bytes = Math.addExact(bytes, file.length());
                }
                if (actual.next() != null)
                    throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_INVALID,
                        "Terrain has undeclared files: " + source, null);
                if (found != fileCount)
                    throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_MISSING,
                        "Terrain files are missing from the retained bundle: " + source, null);
            }
        } catch (ArithmeticException overflow) {
            throw new IOException("Lobby copy storage budget overflow", overflow);
        }
    }

    @Override public UUID saveOwnerId() { return owner; }
    @Override public UUID operationId() { return operation; }
    @Override public LobbyReleaseIdentity identity() { return identity; }

    @Override public Rows rows() throws IOException {
        var names = directories.finish();
        var files = bundle.inventory(cancellation);
        return new Rows() {
            @Override public String nextDirectory() throws IOException { return names.next(); }

            @Override public LobbyCopyPlan.File nextFile() throws IOException {
                for (LobbyRelease.Artifact file; (file = files.next()) != null;) {
                    if (!file.path().startsWith(prefix)) continue;
                    String relative = file.path().substring(prefix.length());
                    if (terrainPath(relative)) return new LobbyCopyPlan.File(relative, file.length(), file.sha256());
                }
                return null;
            }

            @Override public void close() throws IOException { try (files) { names.close(); } }
        };
    }

    void requireSpace(Path storage) throws IOException {
        StorageBudget.require(Files.getFileStore(storage).getUsableSpace(), bytes);
    }

    void verifyCopy(Path staging, boolean complete) throws IOException {
        PrimaryLobbyFiles.checkDirectories(staging);
        if (!complete && Files.notExists(staging, LinkOption.NOFOLLOW_LINKS)) return;

        try (var copiedDirectories = new SortedPathInventory(Comparator.naturalOrder(), cancellation::check);
                var copiedFiles = new SortedPathInventory(Comparator.naturalOrder(), cancellation::check)) {
            FileTreeOps.visit(staging, cancellation, path -> {
                if (path.equals(staging)) return;
                String name = LobbyCopyPlan.copyPath(staging, path);
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) copiedDirectories.add(name);
                else { PrimaryLobbyFiles.checkFile(path); copiedFiles.add(name); }
            });
            verifyDirectories(staging, copiedDirectories, complete);
            long found = 0;
            try (var actual = copiedFiles.finish(); var expected = rows()) {
                var allowed = expected.nextFile();
                for (String name; (name = actual.next()) != null;) {
                    while (allowed != null && allowed.path().compareTo(name) < 0) allowed = expected.nextFile();
                    if (allowed == null || !allowed.path().equals(name))
                        throw new PrimaryLobbyInstaller.IdentityException("Undeclared lobby copy file " + staging.resolve(name));
                    var path = PackagePaths.resolve(staging, name);
                    long length = Files.size(path);
                    boolean owned = length == allowed.length()
                        ? allowed.sha256().equals(LobbyCopyPlan.digest(path, cancellation))
                        : !complete && length < allowed.length()
                            && LobbyCopyPlan.isPrefix(path, PackagePaths.resolve(source, name), length, cancellation);
                    if (!owned) throw new PrimaryLobbyInstaller.IdentityException("Changed lobby copy path " + path);
                    found++;
                    allowed = expected.nextFile();
                }
            }
            if (complete && found != fileCount) throw new PrimaryLobbyInstaller.IdentityException("Incomplete lobby copy " + staging);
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

    private static boolean terrainPath(String path) {
        int slash = path.indexOf('/');
        return slash >= 0 && PrimaryLobbyJournalStore.DIRECTORIES.contains(path.substring(0, slash));
    }

    @Override public void close() throws IOException { directories.close(); }
}
