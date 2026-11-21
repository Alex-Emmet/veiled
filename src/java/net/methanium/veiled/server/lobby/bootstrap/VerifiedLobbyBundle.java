package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.StorageBudget;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

public final class VerifiedLobbyBundle {
    private static final String MANIFEST = "release.json";

    private final Path worldRoot;
    private final LobbyRelease release;
    private final LobbyReleaseIdentity identity;
    private final SpatialArtifactPins pins;

    private VerifiedLobbyBundle(Path directory, LobbyRelease release, LobbyReleaseIdentity identity, SpatialArtifactPins pins) {
        this.worldRoot = directory.resolve("worlds");
        this.release = release;
        this.identity = identity;
        this.pins = pins;
    }

    public Path worldRoot() {
        return worldRoot;
    }

    public WorldTemplateStore templates() {
        return WorldTemplateStore.readOnly(worldRoot.resolve("templates"));
    }

    public AcousticArtifactStore acoustics() {
        return AcousticArtifactStore.readOnly(worldRoot.resolve("acoustics"));
    }

    public AutoCloseable retain() {
        return pins.pin(identity.templateId(), identity.artifactRevision());
    }

    public void requireMatches(PrimaryLobbyReceipt receipt, LobbyRelease release) {
        if (!receipt.identity().equals(identity) || !this.release.equals(release)
                || !receipt.verifiedBundleId().equals(identity.releaseManifestSha256())) {
            throw new IllegalArgumentException("Installed primary lobby bundle does not match its receipt");
        }
    }

    LobbyReleaseIdentity identity() {
        return identity;
    }

    LobbyRelease release() {
        return release;
    }

    static VerifiedLobbyBundle build(Path bundles, Path worldRoot, byte[] manifest, LobbyRelease release,
            SpatialArtifactPins pins, IoCancellation cancellation) throws IOException {
        cancellation.check();
        var identity = identity(manifest, release);
        Path target = bundles.resolve(identity.releaseManifestSha256());
        if (PrimaryLobbyFiles.exists(target)) return open(target, identity, pins, cancellation);
        PrimaryLobbyFiles.mkdir(bundles);
        long required = StorageBudget.RESERVE_BYTES + manifest.length;
        try {
            for (var artifact : release.artifacts()) required = Math.addExact(required, artifact.length());
        } catch (ArithmeticException invalid) {
            throw new IOException("Primary lobby bundle storage budget overflow", invalid);
        }
        StorageBudget.require(Files.getFileStore(bundles).getUsableSpace(), required);

        Path staging = bundles.resolve(".staging");
        clearStaging(bundles);
        try {
            PrimaryLobbyFiles.mkdir(staging);
            Files.write(staging.resolve(MANIFEST), manifest);
            byte[] buffer = new byte[64 * 1024];
            for (var artifact : release.artifacts()) {
                cancellation.check();
                Path source = PackagePaths.resolve(worldRoot, artifact.path());
                Path destination = PackagePaths.resolve(staging.resolve("worlds"), artifact.path());
                PrimaryLobbyFiles.checkFile(source);
                PrimaryLobbyFiles.mkdir(destination.getParent());
                try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS);
                        var output = Files.newOutputStream(destination, java.nio.file.StandardOpenOption.CREATE_NEW)) {
                    for (int count; (count = input.read(buffer)) != -1;) {
                        cancellation.check();
                        output.write(buffer, 0, count);
                    }
                }
            }
            open(staging, identity, pins, cancellation);
            DurableFiles.forceTree(staging, cancellation);
            PrimaryLobbyFiles.move(staging, target);
            return new VerifiedLobbyBundle(target, release, identity, pins);
        } finally {
            clearStaging(bundles);
        }
    }

    static void clearStaging(Path bundles) throws IOException {
        Path staging = bundles.resolve(".staging");
        PrimaryLobbyFiles.checkDirectories(staging);
        if (PrimaryLobbyFiles.exists(staging)) {
            FileTreeOps.deleteTree(staging);
            DurableFiles.forceDirectory(bundles);
        }
    }

    static VerifiedLobbyBundle open(Path directory, LobbyReleaseIdentity expected, SpatialArtifactPins pins) throws IOException {
        return open(directory, expected, pins, new IoCancellation());
    }

    static VerifiedLobbyBundle open(Path directory, LobbyReleaseIdentity expected, SpatialArtifactPins pins,
            IoCancellation cancellation) throws IOException {
        cancellation.check();
        Path manifest = directory.resolve(MANIFEST);
        PrimaryLobbyFiles.checkFile(manifest);
        if (Files.size(manifest) > 16 * 1024 * 1024) throw new IOException("Lobby bundle manifest is too large");
        byte[] bytes = LobbyReleaseStore.readManifestFile(manifest, cancellation);
        LobbyRelease release = LobbyReleaseStore.decodeManifest(expected.releaseId(), bytes);
        if (!identity(bytes, release).equals(expected)) throw new IOException("Primary lobby bundle identity mismatch");
        var bundle = new VerifiedLobbyBundle(directory, release, expected, pins);
        bundle.verify(cancellation);
        return bundle;
    }

    private void verify(IoCancellation cancellation) throws IOException {
        LobbyReleaseStore.verifyFiles(worldRoot, release, cancellation);
        Set<String> paths = new HashSet<>();
        for (var file : release.artifacts()) paths.add(file.path());
        try (var files = Files.walk(worldRoot)) {
            var entries = files.iterator();
            while (entries.hasNext()) {
                cancellation.check();
                Path file = entries.next();
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !paths.remove(PackagePaths.relative(worldRoot, file))) {
                    throw new IOException("Unexpected primary lobby bundle entry " + file);
                }
            }
        }
        if (!paths.isEmpty()) throw new IOException("Incomplete primary lobby bundle");
        for (var store : Set.of(templates(), templates().matchVariants())) {
            var validation = store.validate(identity.templateId(), identity.artifactRevision(), true, cancellation);
            if (!validation.valid()) throw new IOException(validation.reason());
        }
    }

    private static LobbyReleaseIdentity identity(byte[] bytes, LobbyRelease release) {
        var map = release.definition();
        return new LobbyReleaseIdentity(release.releaseId(), map.worldTemplateId(), map.revision(),
            map.artifactRevision(), PrimaryLobbyFiles.digest(bytes));
    }
}
