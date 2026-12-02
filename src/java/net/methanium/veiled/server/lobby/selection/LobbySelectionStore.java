package net.methanium.veiled.server.lobby.selection;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.methanium.veiled.server.lobby.PublicLobbyConfig;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

public final class LobbySelectionStore {
    private static final int MAX_BYTES = 64 * 1024;
    private static final int MAX_PROPERTIES = 1024 * 1024;
    private final Path legacyPath;
    private final Path documentPath;
    private final AtomicDocumentStore<LobbySelectionDocument> document;

    public LobbySelectionStore(Path legacyPath) {
        this(legacyPath, new AtomicDocumentStore.FileOperations() {});
    }

    LobbySelectionStore(Path legacyPath, AtomicDocumentStore.FileOperations files) {
        this.legacyPath = legacyPath;
        documentPath = legacyPath.resolveSibling("lobby-selection.json");
        document = new AtomicDocumentStore<>(documentPath, MAX_BYTES, LobbySelectionCodec::decode, files);
    }

    public PublicLobbyConfig readConfig() throws IOException {
        return loadOrImport(null);
    }

    public PublicLobbyConfig loadOrImport(LobbyReleaseStore releases) throws IOException {
        var current = read();
        if (current.isPresent()) {
            var snapshot = current.orElseThrow();
            if (releases == null) return config(snapshot);
            var accepted = document.prepare("lobby-selection-startup", snapshot.value().commitId(), current, snapshot.bytes());
            return requireCommitted(document.reconcile(accepted));
        }

        var legacy = AtomicDocumentStore.readBytes(legacyPath, MAX_PROPERTIES);
        var config = LobbySelectionCodec.decodeLegacy(legacy.orElse(new byte[0]));
        if (legacy.isEmpty() || releases == null) return config;

        var bytes = legacy.orElseThrow();
        String digest = PackageHashes.sha256(bytes);
        new AtomicDocumentStore<>(legacyPath, MAX_PROPERTIES, LobbySelectionCodec::decodeLegacy)
            .retainBackup(documentPath.resolveSibling("lobby-selection-import").resolve(digest + ".properties"), bytes);
        Optional<LobbySelectionDocument.Target> target = Optional.empty();
        if (!config.release().isEmpty()) {
            try {
                target = Optional.of(new LobbySelectionDocument.Target.Pinned(releases.readDocument(config.release()).identity()));
            } catch (IOException unreadable) {
                target = Optional.of(new LobbySelectionDocument.Target.LegacyId(config.release()));
            }
        }

        var candidate = new LobbySelectionDocument(LobbySelectionDocument.SCHEMA, UUID.randomUUID(), 0, config.enabled(),
            target, config.stabilityMillis(), Optional.of(digest));
        var attempt = document.prepare("lobby-selection-import", candidate.commitId(), Optional.empty(),
            LobbySelectionCodec.encode(candidate));
        return requireCommitted(document.write(attempt));
    }

    private static PublicLobbyConfig requireCommitted(DurableWriteResult<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> result)
            throws IOException {
        return switch (result) {
            case DurableWriteResult.Committed<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> committed ->
                config(committed.value());
            case DurableWriteResult.NotCommitted<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> rejected -> throw rejected.cause();
            case DurableWriteResult.Unresolved<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> uncertain -> throw uncertain.cause();
        };
    }

    Optional<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> read() throws IOException {
        return document.read();
    }

    AtomicDocumentStore.Attempt<LobbySelectionDocument> prepare(UUID operationId, LobbySelectionState desired,
            PublicLobbyConfig confirmed) throws IOException {
        var prior = confirmed.selectionDocument();
        var candidate = new LobbySelectionDocument(LobbySelectionDocument.SCHEMA, operationId,
            Math.incrementExact(prior.map(snapshot -> snapshot.value().revision()).orElse(0L)),
            desired.enabled(), desired.target(), desired.stabilityMillis(),
            prior.flatMap(snapshot -> snapshot.value().legacySourceSha256()));
        return document.prepare("lobby-selection", operationId, prior, LobbySelectionCodec.encode(candidate));
    }

    DurableWriteResult<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> write(
            AtomicDocumentStore.Attempt<LobbySelectionDocument> attempt) {
        return document.write(attempt);
    }

    DurableWriteResult<AtomicDocumentStore.Snapshot<LobbySelectionDocument>> reconcile(
            AtomicDocumentStore.Attempt<LobbySelectionDocument> attempt) {
        return document.reconcile(attempt);
    }

    static PublicLobbyConfig config(AtomicDocumentStore.Snapshot<LobbySelectionDocument> snapshot) {
        var config = snapshot.value().config();
        return new PublicLobbyConfig(config.enabled(), config.release(), config.stabilityMillis(), config.pinnedIdentity(), Optional.of(snapshot));
    }
}
