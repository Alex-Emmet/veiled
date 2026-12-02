package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.SortedPathInventory;
import net.methanium.veiled.hosting.catalogue.archive.StorageBudget;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyReleaseCodec;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventoryReader;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

final class RetainedLobbyCopyInventory implements LobbyCopyInventory, AutoCloseable {
    private static final String WORLD_PREFIX = "worlds/";
    private final Path metadata;
    private final BundleRepairIntent intent;
    private final LobbyReleaseCodec.Document document;
    private final SortedPathInventory directories;
    private final SortedPathInventory metadataNames;
    private final IoCancellation cancellation;

    static RetainedLobbyCopyInventory open(BundleRepairIntent intent, LobbyReleaseCodec.Document document,
            IoCancellation cancellation) throws IOException {
        if (!(document.release().inventory() instanceof LobbyArtifactInventory.Inline))
            throw new IOException("Paged copy requires its metadata source");
        return open(intent, document, cancellation, null);
    }

    static RetainedLobbyCopyInventory open(BundleRepairIntent intent, LobbyReleaseCodec.Document document,
            IoCancellation cancellation, Path metadata) throws IOException {
        var inventory = new RetainedLobbyCopyInventory(intent, document, cancellation, metadata);
        try {
            inventory.inventoryDirectories();
            return inventory;
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(inventory, failure);
            throw failure;
        }
    }

    private RetainedLobbyCopyInventory(BundleRepairIntent intent, LobbyReleaseCodec.Document document,
            IoCancellation cancellation, Path metadata) throws IOException {
        this.metadata = metadata;
        this.intent = intent;
        this.document = document;
        this.cancellation = cancellation;
        directories = new SortedPathInventory(Comparator.naturalOrder(), cancellation::check);
        metadataNames = new SortedPathInventory(Comparator.naturalOrder(), cancellation::check);
    }

    private LobbyArtifactInventory.Cursor artifacts() throws IOException {
        return LobbyArtifactInventoryReader.open(metadata, document.release().inventory(), () -> {}, cancellation);
    }

    private java.util.stream.Stream<Path> metadataFiles() throws IOException {
        if (!(document.release().inventory() instanceof LobbyArtifactInventory.Paged paged))
            return java.util.stream.Stream.empty();
        return Files.walk(PackagePaths.resolve(metadata, paged.locator()).getParent())
            .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS));
    }

    private void inventoryDirectories() throws IOException {
        try (var paths = new SortedPathInventory(Comparator.naturalOrder(), cancellation::check)) {
            try (var artifacts = artifacts()) {
                for (LobbyRelease.Artifact file; (file = artifacts.next()) != null;) paths.add(WORLD_PREFIX + file.path());
            }
            try (var files = metadataFiles()) {
                var iterator = files.iterator();
                while (iterator.hasNext()) {
                    String name = PackagePaths.relative(metadata, iterator.next());
                    paths.add(name);
                    metadataNames.add(name);
                }
            }
            try (var sorted = paths.finish()) {
                String prior = "";
                for (String file; (file = sorted.next()) != null;) {
                    cancellation.check();
                    for (int slash = file.indexOf('/'); slash >= 0; slash = file.indexOf('/', slash + 1)) {
                        String directory = file.substring(0, slash);
                        if (!prior.startsWith(directory + "/")) directories.add(directory);
                    }
                    prior = file;
                }
            }
        }
        try (var folded = new SortedPathInventory(String.CASE_INSENSITIVE_ORDER, cancellation::check);
                var rows = rows()) {
            for (String dir; (dir = rows.nextDirectory()) != null;) folded.add(dir);
            for (LobbyCopyPlan.File file; (file = rows.nextFile()) != null;) folded.add(file.path());
            try (var checked = folded.finish()) {
                while (checked.next() != null) cancellation.check();
            }
        }
    }

    @Override public UUID saveOwnerId() { return intent.saveOwnerId(); }
    @Override public UUID operationId() { return intent.operationId(); }
    @Override public LobbyReleaseIdentity identity() { return intent.identity(); }

    @Override public Rows rows() throws IOException {
        var names = directories.finish();
        var artifacts = artifacts();
        var metadataRows = metadataNames.finish();
        return new Rows() {
            private boolean manifest = true;

            @Override public String nextDirectory() throws IOException { return names.next(); }

            @Override public LobbyCopyPlan.File nextFile() throws IOException {
                cancellation.check();
                if (manifest) {
                    manifest = false;
                    return new LobbyCopyPlan.File(VerifiedLobbyBundle.MANIFEST, document.encodedLength(),
                        identity().releaseManifestSha256());
                }
                var file = artifacts.next();
                if (file == null) {
                    String name = metadataRows.next();
                    if (name == null) return null;
                    var path = PackagePaths.resolve(metadata, name);
                    return new LobbyCopyPlan.File(PackagePaths.relative(metadata, path), Files.size(path), LobbyCopyPlan.digest(path, cancellation));
                }
                return new LobbyCopyPlan.File(WORLD_PREFIX + file.path(), file.length(), file.sha256());
            }

            @Override public void close() throws IOException { try (artifacts; metadataRows) { names.close(); } }
        };
    }

    void requireSpace(Path storage) throws IOException {
        long bytes = StorageBudget.RESERVE_BYTES;
        try (var rows = rows()) {
            for (LobbyCopyPlan.File file; (file = rows.nextFile()) != null;) bytes = Math.addExact(bytes, file.length());
        } catch (ArithmeticException overflow) {
            throw new IOException("Lobby copy storage budget overflow", overflow);
        }
        StorageBudget.require(Files.getFileStore(storage).getUsableSpace(), bytes);
    }

    void requirePartial(Path target, Function<String, Path> source) throws IOException {
        PrimaryLobbyFiles.checkDirectories(target);
        if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) return;

        long verified = 0;
        try (var rows = rows()) {
            for (String name; (name = rows.nextDirectory()) != null;) {
                cancellation.check();
                Path path = PackagePaths.resolve(target, name);
                if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) continue;
                PrimaryLobbyFiles.checkDirectories(path);
                verified = Math.incrementExact(verified);
            }
            for (LobbyCopyPlan.File file; (file = rows.nextFile()) != null;) {
                Path path = PackagePaths.resolve(target, file.path());
                if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) continue;
                PrimaryLobbyFiles.checkFile(path);
                long length = Files.size(path);
                boolean owned = length == file.length()
                    ? file.sha256().equals(LobbyCopyPlan.digest(path, cancellation))
                    : length < file.length() && matchesPrefix(file, path, source.apply(file.path()), length);
                if (!owned) throw new PrimaryLobbyInstaller.IdentityException("Changed lobby copy path " + path);
                verified = Math.incrementExact(verified);
            }
        }

        long[] remaining = {verified};
        FileTreeOps.visit(target, cancellation, path -> {
            if (!path.equals(target) && --remaining[0] < 0)
                throw new PrimaryLobbyInstaller.IdentityException("Undeclared lobby copy path in " + target);
        });
        if (remaining[0] != 0) throw new PrimaryLobbyInstaller.IdentityException("Lobby copy changed during verification: " + target);
    }

    private boolean matchesPrefix(LobbyCopyPlan.File file, Path partial, Path origin, long length) throws IOException {
        return file.sha256().equals(LobbyCopyPlan.digest(origin, cancellation))
            && LobbyCopyPlan.isPrefix(partial, origin, length, cancellation);
    }

    @Override public void close() throws IOException { try (metadataNames) { directories.close(); } }
}
