package net.methanium.veiled.server.lobby;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.infrastructure.persistence.VersionedJsonEnvelope;
import net.methanium.veiled.infrastructure.persistence.WriteIdentity;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

public final class LobbyManifestRecovery {
    private static final String INTENT_TYPE = "veiled-lobby-manifest-quarantine";
    private static final String RECEIPT_TYPE = "veiled-lobby-manifest-quarantine-receipt";
    private static final int MAX_INTENT_BYTES = 8_192;

    public record Evidence(String basename, long byteLength, String sha256, long inventoryGeneration,
            String diagnosticCode) {
        public Evidence {
            if (basename == null || basename.length() > 512 || !basename.endsWith(".json")
                    || !Path.of(basename).getFileName().toString().equals(basename)
                    || byteLength < 0 || inventoryGeneration < 0
                    || sha256 == null || !sha256.matches("[a-f0-9]{64}")) {
                throw new IllegalArgumentException("Invalid raw lobby manifest evidence");
            }
            Objects.requireNonNull(diagnosticCode);
        }
    }

    public record QuarantineRequest(UUID operationId, Evidence expected) {
        public QuarantineRequest {
            Objects.requireNonNull(operationId);
            Objects.requireNonNull(expected);
        }
    }

    public record Quarantined(Evidence evidence, Path archive) {}

    @FunctionalInterface
    interface Checkpoint { void reached(String step) throws IOException; }

    private record Receipt(QuarantineRequest request, String disposition) {}
    private record FileEvidence(long bytes, String digest) {}

    private final Path directory;
    private final Path pendingPath;
    private final AtomicDocumentStore<QuarantineRequest> pending;
    private final SpatialArtifactPins pins;
    private final String pinOwner;
    private final Checkpoint checkpoint;
    private volatile QuarantineRequest unresolved;

    LobbyManifestRecovery(Path directory, SpatialArtifactPins pins) {
        this(directory, pins, step -> {});
    }

    LobbyManifestRecovery(Path directory, SpatialArtifactPins pins, Checkpoint checkpoint) {
        this.directory = directory;
        this.pins = pins;
        this.checkpoint = checkpoint;
        pendingPath = directory.resolve(".manifest-quarantine.pending");
        pinOwner = "lobby-manifest-quarantine:" + directory;
        pending = new AtomicDocumentStore<>(pendingPath, MAX_INTENT_BYTES, LobbyManifestRecovery::decode);
    }

    Optional<UUID> unresolvedOperation() {
        var attempt = unresolved;
        return attempt == null ? Optional.empty() : Optional.of(attempt.operationId());
    }

    boolean refreshPending() throws IOException {
        try {
            var document = pending.read();
            if (document.isPresent()) {
                var request = document.orElseThrow().value();
                if (unresolved != null && !unresolved.equals(request)) throw new IOException("Lobby manifest quarantine intent changed");
                unresolved = request;
            }
            pins.retain(pinOwner, Set.of(), unresolved == null);
            return unresolved != null;
        } catch (IOException failure) {
            pins.unreadable(pinOwner);
            throw failure;
        }
    }

    Evidence inspect(LobbyReleaseInventory.Snapshot snapshot, UUID handle, IoCancellation cancellation) throws IOException {
        var entry = snapshot.entries().stream()
            .filter(row -> handle.equals(row.incidentId()) && row.identity() == null).findFirst()
            .orElseThrow(() -> new IOException("Unknown or stale lobby manifest incident " + handle));
        Path file = entry.path();
        String name = file.getFileName().toString();
        if (!directory.equals(file.getParent()) || !name.endsWith(".json")) {
            throw new IOException("Incident does not identify a release manifest");
        }
        var raw = evidence(file, cancellation);
        String id = name.substring(0, name.length() - ".json".length());
        String code;
        if (!LobbyRelease.validId(id)) {
            code = "invalid-name";
        } else if (raw.bytes() > LobbyReleaseCodec.MAX_BYTES) {
            code = "oversized";
        } else {
            var bytes = LobbyReleaseStore.readManifestFile(file, cancellation);
            if (bytes.length != raw.bytes() || !PackageHashes.sha256(bytes).equals(raw.digest())) {
                throw new IOException("Raw lobby manifest changed during inspection");
            }
            try {
                LobbyReleaseCodec.decode(id, bytes);
                throw new IOException("Release manifest is valid now. Rebuild the inventory.");
            } catch (LobbyReleaseCodec.RepublishingRequired unsupported) {
                code = "unsupported-format";
            } catch (LobbyReleaseCodec.InvalidManifest invalid) {
                code = "malformed";
            }
        }
        return new Evidence(name, raw.bytes(), raw.digest(), snapshot.generation(), code);
    }

    DurableWriteResult<Quarantined> quarantine(QuarantineRequest request, IoCancellation cancellation) throws IOException {
        if (refreshPending()) throw new IOException("Reconcile the pending lobby manifest quarantine first");

        Path source = source(request);
        var expected = request.expected();
        requireEvidence(source, expected, cancellation);
        Path archive = archive(request);
        if (!Files.notExists(archive, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Manifest quarantine operation already exists");
        Path parent = archive.getParent();
        if (!Files.notExists(parent, LinkOption.NOFOLLOW_LINKS) && !parent.toRealPath().equals(parent)) {
            throw new IOException("Invalid manifest quarantine root");
        }
        DurableFiles.createDirectories(archivedManifest(request).getParent());
        if (!archive.toRealPath().equals(archive)) throw new IOException("Invalid manifest quarantine directory");

        unresolved = request;
        pins.unreadable(pinOwner);
        IOException failure = null;
        try {
            pending.retainBackup(pendingPath, encode(INTENT_TYPE, request));
            cancellation.check();
            requireEvidence(source, expected, cancellation);
            checkpoint.reached("before-manifest-quarantine");
            Files.move(source, archivedManifest(request), StandardCopyOption.ATOMIC_MOVE);
            checkpoint.reached("after-manifest-quarantine");
        } catch (IOException error) {
            failure = error;
        }
        return reconcile(request.operationId(), failure, cancellation);
    }

    DurableWriteResult<Quarantined> reconcile(UUID operation, IOException mutationFailure, IoCancellation cancellation)
            throws IOException {
        refreshPending();
        var request = unresolved;
        if (request == null || !request.operationId().equals(operation)) throw new IOException("Unknown manifest quarantine operation");

        Path source = source(request);
        Path target = archivedManifest(request);
        var expected = request.expected();
        var identity = new WriteIdentity("lobby-manifest-quarantine", operation, expected.sha256(), Optional.of(expected.sha256()));
        try {
            if (!target.getParent().equals(target.getParent().toRealPath())) throw new IOException("Invalid manifest recovery directory");

            var original = optionalEvidence(source, cancellation);
            var archived = optionalEvidence(target, cancellation);
            if (matches(original, expected) && archived.isEmpty()) {
                establish(request, source, target, "not-committed");
                return new DurableWriteResult.NotCommitted<>(Optional.empty(),
                    mutationFailure == null ? new IOException("Manifest remains at its original path") : mutationFailure, List.of());
            }
            if (original.isEmpty() && matches(archived, expected)) {
                establish(request, target, source, "committed");
                return new DurableWriteResult.Committed<>(new Quarantined(expected, target), List.of());
            }
            throw new IOException("Uncertain raw manifest quarantine paths for " + expected.basename());
        } catch (IOException error) {
            if (mutationFailure != null && mutationFailure != error) error.addSuppressed(mutationFailure);
            return new DurableWriteResult.Unresolved<>(identity, error, List.of());
        }
    }

    private void establish(QuarantineRequest request, Path present, Path absent, String disposition) throws IOException {
        DurableFiles.forceFileMove(present, absent);
        pending.retainBackup(archive(request).resolve("receipt.json"), encode(RECEIPT_TYPE, new Receipt(request, disposition)));
        Files.deleteIfExists(pendingPath);
        DurableFiles.forceDirectory(directory);
        unresolved = null;
        pins.retain(pinOwner, Set.of(), true);
    }

    private Path source(QuarantineRequest request) {
        return directory.resolve(request.expected().basename());
    }

    private Path archive(QuarantineRequest request) {
        return directory.resolve("manifest-recovery").resolve(request.operationId().toString());
    }

    private Path archivedManifest(QuarantineRequest request) {
        return archive(request).resolve("manifest").resolve(request.expected().basename());
    }

    private static boolean matches(Optional<FileEvidence> raw, Evidence expected) {
        return raw.filter(file -> file.bytes() == expected.byteLength() && file.digest().equals(expected.sha256())).isPresent();
    }

    private static void requireEvidence(Path path, Evidence expected, IoCancellation cancellation) throws IOException {
        if (!matches(Optional.of(evidence(path, cancellation)), expected)) throw new IOException("Reviewed raw manifest changed: " + path);
    }

    private static Optional<FileEvidence> optionalEvidence(Path path, IoCancellation cancellation) throws IOException {
        try {
            return Optional.of(evidence(path, cancellation));
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }
    }

    private static FileEvidence evidence(Path path, IoCancellation cancellation) throws IOException {
        var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile() || !path.equals(path.toRealPath())) {
            throw new IOException("Raw manifest is not a regular file: " + path);
        }
        long deadline = System.nanoTime() + java.time.Duration.ofMinutes(2).toNanos();
        PackageHashes.Content raw;
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            raw = PackageHashes.inspect(input, () -> {
                cancellation.check();
                if (System.nanoTime() - deadline >= 0) throw new IOException("Raw manifest inspection exceeded its time budget");
            });
        }
        long bytes = raw.byteLength();
        var after = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (attributes.size() != bytes || after.size() != bytes || !Objects.equals(attributes.fileKey(), after.fileKey())
                || !attributes.lastModifiedTime().equals(after.lastModifiedTime())) {
            throw new IOException("Raw manifest changed during inspection: " + path);
        }
        return new FileEvidence(bytes, raw.sha256());
    }

    private static QuarantineRequest decode(byte[] bytes) throws IOException {
        var document = StrictJson.parse(bytes);
        if (!document.has("documentType")) throw new IOException("Manifest quarantine requires a versioned intent");
        return StrictJson.decode(VersionedJsonEnvelope.unwrapOrLegacy(document, INTENT_TYPE,
            Set.of("operationId", "expected")), QuarantineRequest.class);
    }

    private static byte[] encode(String type, Record value) {
        var payload = StrictJson.GSON.toJsonTree(value).getAsJsonObject();
        return StrictJson.GSON.toJson(VersionedJsonEnvelope.wrap(type, payload)).getBytes(StandardCharsets.UTF_8);
    }
}
