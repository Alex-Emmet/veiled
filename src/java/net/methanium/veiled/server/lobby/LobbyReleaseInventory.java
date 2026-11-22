package net.methanium.veiled.server.lobby;

import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.infrastructure.persistence.WriteIdentity;
import net.methanium.veiled.infrastructure.persistence.VersionedJsonEnvelope;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class LobbyReleaseInventory {
    private static final int MAX_MANIFESTS = 16_384;
    private static final int MAX_INTENT_BYTES = 8_192;
    private static final String RETIREMENT_DOCUMENT = "veiled-lobby-release-retirement";

    public record Entry(Path path, LobbyReleaseIdentity identity, String diagnostic, UUID incidentId) {
        public Entry(Path path, LobbyReleaseIdentity identity, String diagnostic) {
            this(path, identity, diagnostic, null);
        }
    }
    public record Snapshot(long generation, List<Entry> entries, boolean complete) {
        public Snapshot { entries = List.copyOf(entries); }
    }
    public record RetireRequest(UUID operationId, String releaseId, String digest, long generation) {}
    public record RetiredRelease(LobbyReleaseIdentity identity, Path path) {}
    private record RetirementIntent(UUID operationId, LobbyReleaseIdentity identity) {}
    private record Retirement(WriteIdentity operation, LobbyReleaseIdentity identity, Path source, Path target) {}

    private final LobbyReleaseStore releases;
    private final Path directory;
    private final SpatialArtifactPins pins;
    private final String retentionOwner;
    private final Path pendingPath;
    private final AtomicDocumentStore<RetirementIntent> pending;
    private final LobbyManifestRecovery manifestRecovery;
    private volatile Snapshot snapshot = new Snapshot(ThreadLocalRandom.current().nextLong(1L << 53), List.of(), false);
    private volatile Retirement unresolved;

    LobbyReleaseInventory(LobbyReleaseStore releases, Path directory, SpatialArtifactPins pins) {
        this.releases = releases;
        this.directory = directory;
        this.pins = pins;
        retentionOwner = "lobby-release-inventory:" + directory;
        pendingPath = directory.resolve(".retirement.pending");
        manifestRecovery = new LobbyManifestRecovery(directory, pins);
        pending = new AtomicDocumentStore<>(pendingPath, MAX_INTENT_BYTES,
            bytes -> StrictJson.decode(VersionedJsonEnvelope.unwrapOrLegacy(StrictJson.parse(bytes),
                RETIREMENT_DOCUMENT, Set.of("operationId", "identity")), RetirementIntent.class));
    }

    LobbyManifestRecovery manifestRecovery() { return manifestRecovery; }

    void requireUnarchivedId(String releaseId) throws IOException {
        String filename = releases.path(releaseId).getFileName().toString();
        requireAbsentFromArchive(directory.resolve("retired"), Path.of(filename));
        requireAbsentFromArchive(directory.resolve("manifest-recovery"), Path.of("manifest", filename));
    }

    private static void requireAbsentFromArchive(Path root, Path filename) throws IOException {
        if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) return;
        if (!root.toRealPath().equals(root)) throw new IOException("Invalid lobby release archive: " + root);

        try (var folders = Files.newDirectoryStream(root)) {
            for (var folder : folders) {
                if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Invalid lobby release archive member: " + folder);
                }
                var candidate = folder.resolve(filename);
                if (!Files.notExists(candidate, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Lobby release ID is reserved by its archive: " + filename.getFileName());
                }
            }
        } catch (java.nio.file.DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    public Optional<UUID> unresolvedOperation() {
        var attempt = unresolved;
        return attempt == null ? Optional.empty() : Optional.of(attempt.operation().operationId());
    }

    void defer() {
        boolean absent = Files.notExists(directory, LinkOption.NOFOLLOW_LINKS);
        pins.retain(retentionOwner, Set.of(), absent);
        snapshot = new Snapshot(snapshot.generation(), List.of(), absent);
    }

    synchronized Snapshot rebuild(IoCancellation cancellation) {
        var entries = new ArrayList<Entry>();
        try {
            if (!Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) {
                releases.requireDirectory();
                try (var paths = Files.list(directory)) {
                    var manifests = paths.filter(path -> path.getFileName().toString().endsWith(".json"))
                        .limit(MAX_MANIFESTS + 1L).sorted().iterator();
                    while (manifests.hasNext()) {
                        cancellation.check();
                        if (entries.size() >= MAX_MANIFESTS) throw new IOException("Lobby release inventory exceeds its limit");
                        Path path = manifests.next();
                        var filename = path.getFileName().toString();
                        String id = filename.substring(0, filename.length() - ".json".length());
                        try {
                            entries.add(new Entry(path, releases.readDocument(id, cancellation).identity(), null));
                        } catch (IOException | IllegalArgumentException failure) {
                            entries.add(issue(path, "invalid-manifest", failure));
                        }
                    }
                }
            }
        } catch (IOException | UncheckedIOException failure) {
            entries.add(issue(directory, "inventory-unreadable", failure));
        }
        try {
            readPending();
        } catch (IOException failure) {
            entries.add(issue(pendingPath, "retirement-unreadable", failure));
            pins.unreadable(retentionOwner + ":retirement");
        }
        try {
            if (manifestRecovery.refreshPending()) {
                entries.add(new Entry(directory.resolve(".manifest-quarantine.pending"), null, "manifest-quarantine-pending",
                    manifestRecovery.unresolvedOperation().orElse(null)));
            }
        } catch (IOException failure) {
            entries.add(issue(directory, "manifest-quarantine-unreadable", failure));
        }
        cancellation.check();
        var keys = new HashSet<SpatialArtifactPins.ArtifactKey>();
        for (var entry : entries) {
            if (entry.identity() != null) keys.add(key(entry.identity()));
        }
        boolean complete = entries.stream().allMatch(entry -> entry.diagnostic() == null);
        pins.retain(retentionOwner, keys, complete);
        snapshot = new Snapshot(Math.incrementExact(snapshot.generation()), entries, complete);
        return snapshot;
    }

    private static Entry issue(Path path, String code, Throwable failure) {
        var incident = UUID.randomUUID();
        net.methanium.veiled.Veiled.LOGGER.warn("Lobby release inventory incident {} for {} ({})", incident, path, code, failure);
        return new Entry(path, null, code, incident);
    }

    synchronized DurableWriteResult<RetiredRelease> retire(RetireRequest request, Set<LobbyReleaseIdentity> retained,
            boolean deploymentComplete) throws IOException {
        readPending();
        if (manifestRecovery.refreshPending()) throw new IOException("Reconcile the pending lobby manifest quarantine first");
        if (unresolved != null) throw new IOException("Reconcile the unresolved release retirement first");
        if (!snapshot.complete() || !deploymentComplete || !pins.retentionComplete() || snapshot.generation() != request.generation()) {
            throw new IOException("Release inventory or deployment retention must be refreshed before retirement");
        }
        var document = releases.readDocument(request.releaseId());
        var identity = document.identity();
        if (!identity.releaseManifestSha256().equals(request.digest())
                || snapshot.entries().stream().noneMatch(entry -> identity.equals(entry.identity()))) {
            throw new IOException("Release differs from the inspected manifest");
        }
        if (retained.stream().anyMatch(root -> root.releaseId().equals(identity.releaseId()))
                || pins.activelyPinned(identity.templateId(), identity.artifactRevision())) {
            throw new IOException("Release is still retained: " + request.releaseId());
        }
        var intent = new RetirementIntent(Objects.requireNonNull(request.operationId()), identity);
        var attempt = retirement(intent);
        Path quarantine = attempt.target().getParent();
        if (!Files.notExists(quarantine.getParent(), LinkOption.NOFOLLOW_LINKS)
                && !quarantine.getParent().toRealPath().equals(quarantine.getParent())) {
            throw new IOException("Invalid retirement root");
        }
        DurableFiles.createDirectories(quarantine);
        if (!quarantine.toRealPath().equals(quarantine)) throw new IOException("Invalid retirement directory");
        if (!Files.notExists(attempt.target(), LinkOption.NOFOLLOW_LINKS)) throw new IOException("Retirement target already exists");

        retainRetirement(attempt);
        var envelope = VersionedJsonEnvelope.wrap(RETIREMENT_DOCUMENT, StrictJson.GSON.toJsonTree(intent).getAsJsonObject());
        byte[] bytes = StrictJson.GSON.toJson(envelope).getBytes(StandardCharsets.UTF_8);
        IOException failure = null;
        try {
            pending.retainBackup(pendingPath, bytes);
            Files.move(attempt.source(), attempt.target(), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException error) {
            failure = error;
        }
        return reconcile(request.operationId(), failure);
    }

    synchronized DurableWriteResult<RetiredRelease> reconcile(UUID operationId, IOException mutationFailure) throws IOException {
        readPending();
        var attempt = unresolved;
        if (attempt == null || !attempt.operation().operationId().equals(operationId)) throw new IOException("Unknown retirement operation");
        try {
            Path retiredDirectory = attempt.target().getParent();
            if (!retiredDirectory.equals(retiredDirectory.toRealPath())) throw new IOException("Invalid retirement directory");
            var original = identity(attempt.source(), attempt.identity().releaseId());
            var retired = identity(attempt.target(), attempt.identity().releaseId());
            if (original.filter(attempt.identity()::equals).isPresent() && retired.isEmpty()) {
                DurableFiles.forceFileMove(attempt.source(), attempt.target());
                clearRetirement();
                return new DurableWriteResult.NotCommitted<>(Optional.empty(),
                    mutationFailure == null ? new IOException("Release remains at its original path") : mutationFailure, List.of());
            }
            if (original.isEmpty() && retired.filter(attempt.identity()::equals).isPresent()) {
                DurableFiles.forceFileMove(attempt.target(), attempt.source());
                clearRetirement();
                rebuild(new IoCancellation());
                return new DurableWriteResult.Committed<>(new RetiredRelease(attempt.identity(), attempt.target()), List.of());
            }
            throw new IOException("Uncertain release retirement paths for " + attempt.identity().releaseId());
        } catch (IOException failure) {
            if (mutationFailure != null && mutationFailure != failure) failure.addSuppressed(mutationFailure);
            return new DurableWriteResult.Unresolved<>(attempt.operation(), failure, List.of());
        }
    }

    private void clearRetirement() throws IOException {
        Files.deleteIfExists(pendingPath);
        DurableFiles.forceDirectory(directory);
        pins.retain(retentionOwner + ":retirement", Set.of(), true);
        unresolved = null;
    }

    void readPending() throws IOException {
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) return;
        releases.requireDirectory();
        var document = pending.read();
        if (document.isPresent()) {
            var attempt = retirement(document.orElseThrow().value());
            if (unresolved != null && !unresolved.equals(attempt)) {
                throw new IOException("Retirement intent changed while the previous operation was unresolved");
            }
            retainRetirement(attempt);
        } else if (unresolved == null) {
            pins.retain(retentionOwner + ":retirement", Set.of(), true);
        }
    }

    private Retirement retirement(RetirementIntent intent) {
        var identity = intent.identity();
        String releaseId = identity.releaseId();
        String digest = identity.releaseManifestSha256();
        var operation = new WriteIdentity("lobby-release-retirement:" + releaseId, intent.operationId(), digest, Optional.of(digest));
        Path source = releases.path(releaseId);
        return new Retirement(operation, identity, source, directory.resolve("retired").resolve(digest).resolve(source.getFileName()));
    }

    private void retainRetirement(Retirement attempt) {
        unresolved = attempt;
        pins.retain(retentionOwner + ":retirement", Set.of(key(attempt.identity())), false);
    }

    private static Optional<LobbyReleaseIdentity> identity(Path path, String releaseId) throws IOException {
        try {
            return Optional.of(LobbyReleaseCodec.decode(releaseId,
                LobbyReleaseStore.readManifestFile(path, new IoCancellation())).identity());
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        }
    }

    private static SpatialArtifactPins.ArtifactKey key(LobbyReleaseIdentity identity) {
        return new SpatialArtifactPins.ArtifactKey(identity.templateId(), identity.artifactRevision());
    }
}
