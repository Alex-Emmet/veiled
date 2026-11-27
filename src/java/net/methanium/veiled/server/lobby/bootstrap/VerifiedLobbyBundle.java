package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventoryReader;
import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.LobbyReleaseCodec;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;

public final class VerifiedLobbyBundle {
    static final String MANIFEST = "release.json";

    public record BundleKey(UUID saveOwnerId, String manifestSha256) {}

    public interface BundleLease extends SpatialArtifactPins.Pin {
        BundleKey key();
    }

    private final Path directory;
    private final Path worldRoot;
    private final UUID owner;
    private final LobbyReleaseCodec.Document document;
    private final SpatialArtifactPins pins;

    private VerifiedLobbyBundle(Path directory, UUID owner, LobbyReleaseCodec.Document document, SpatialArtifactPins pins) {
        this.directory = directory;
        this.worldRoot = directory.resolve("worlds");
        this.owner = owner;
        this.document = document;
        this.pins = pins;
    }

    public LobbyArtifactInventory.Cursor inventory(IoCancellation cancellation) throws IOException {
        return LobbyArtifactInventoryReader.open(directory,
            release().inventory(), retain(), cancellation);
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

    public BundleLease retain() {
        try {
            return RetainedLobbyBundleStore.readLease(directory, owner, identity(), pins);
        } catch (IOException busy) {
            throw new UncheckedIOException(busy);
        }
    }

    public void requireMatches(PrimaryLobbyReceipt receipt, LobbyRelease release) {
        if (!receipt.identity().equals(identity()) || !release().equals(release)
                || !receipt.verifiedBundleId().equals(identity().releaseManifestSha256())) {
            throw new IllegalArgumentException("Installed primary lobby bundle does not match its receipt");
        }
    }

    LobbyReleaseIdentity identity() {
        return document.identity();
    }

    LobbyRelease release() {
        return document.release();
    }

    LobbyReleaseCodec.Document document() {
        return document;
    }

    static VerifiedLobbyBundle open(Path directory, UUID owner, LobbyReleaseIdentity expected, SpatialArtifactPins pins,
            IoCancellation cancellation) throws IOException {
        cancellation.check();
        PrimaryLobbyFiles.checkDirectories(directory);
        Path manifest = directory.resolve(MANIFEST);
        byte[] bytes;
        try {
            bytes = LobbyReleaseStore.readManifestFile(manifest, cancellation);
        } catch (NoSuchFileException missing) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_MISSING,
                "Retained lobby manifest is missing: " + manifest, missing);
        } catch (LobbyReleaseCodec.InvalidManifest invalid) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.MANIFEST_INVALID, invalid.getMessage(), invalid);
        }

        if (!PrimaryLobbyFiles.digest(bytes).equals(expected.releaseManifestSha256())) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.IDENTITY_CHANGED,
                "Retained lobby manifest digest differs: " + manifest, null);
        }
        LobbyReleaseCodec.Document document;
        try {
            document = LobbyReleaseCodec.decode(expected.releaseId(), bytes);
        } catch (LobbyReleaseCodec.InvalidManifest invalid) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.MANIFEST_INVALID, invalid.getMessage(), invalid);
        }
        if (!document.identity().equals(expected)) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.IDENTITY_CHANGED,
                "Retained lobby manifest identity differs: " + manifest, null);
        }
        var bundle = new VerifiedLobbyBundle(directory, owner, document, pins);
        bundle.verify(cancellation);
        return bundle;
    }

    String verifyForInstallation(IoCancellation cancellation) throws IOException {
        return releaseStore().verifyRetained(release(), cancellation);
    }

    Path terrain() {
        return templates().matchVariants().revisionPath(identity().templateId(), identity().artifactRevision()).resolve("dimension");
    }

    String runtimeStem() throws IOException {
        return releaseStore().runtimeStem(release());
    }

    private LobbyReleaseStore releaseStore() {
        return new LobbyReleaseStore(directory, worldRoot, templates(), acoustics(), pins, false);
    }

    private void verify(IoCancellation cancellation) throws IOException {
        try (var entries = Files.list(directory)) {
            var unexpected = entries.filter(path -> !path.equals(worldRoot) && !path.equals(directory.resolve(MANIFEST))
                && !(release().inventory() instanceof LobbyArtifactInventory.Paged
                    && path.equals(directory.resolve("inventory")))).findFirst();
            if (unexpected.isPresent()) {
                throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_INVALID,
                    "Unexpected retained lobby bundle entry " + unexpected.orElseThrow(), null);
            }
        }
        PrimaryLobbyFiles.checkDirectories(worldRoot);
        long remaining;
        try {
            if (release().inventory() instanceof LobbyArtifactInventory.Paged paged) {
                try (var roots = Files.newDirectoryStream(directory.resolve("inventory"))) {
                    for (var root : roots) if (!root.getFileName().toString().equals(paged.rootSha256()))
                        throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_INVALID,
                            "Undeclared lobby inventory root", null);
                }
            }
            remaining = LobbyReleaseStore.verifyFilesAndCount(worldRoot,
                LobbyArtifactInventoryReader.open(directory, release().inventory(),
                    pins.pin(identity().templateId(), identity().artifactRevision()), cancellation), cancellation);
        } catch (NoSuchFileException missing) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_MISSING,
                "Retained lobby artifact is missing", missing);
        } catch (IOException invalid) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_INVALID,
                invalid.getMessage(), invalid);
        }

        try (var files = Files.walk(worldRoot)) {
            var entries = files.iterator();
            while (entries.hasNext()) {
                cancellation.check();
                Path file = entries.next();
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) continue;
                try {
                    PackagePaths.relative(worldRoot, file);
                } catch (IllegalArgumentException invalid) {
                    throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_INVALID,
                        "Invalid retained lobby bundle path " + file, invalid);
                }
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || --remaining < 0) {
                    throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_INVALID,
                        "Unexpected retained lobby bundle entry " + file, null);
                }
            }
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
        if (remaining != 0) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_MISSING,
                "Retained lobby bundle is incomplete", null);
        }
    }
}
