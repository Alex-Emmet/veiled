package net.methanium.veiled.config.persistence;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore.Attempt;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore.Snapshot;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;

public final class DedicatedWaitingConfigStore {
    private final Path path;
    private final AtomicDocumentStore<WaitingConfigurationDocument> documents;

    public DedicatedWaitingConfigStore(Path path) {
        this(path, new AtomicDocumentStore.FileOperations() {});
    }

    public DedicatedWaitingConfigStore(Path path, AtomicDocumentStore.FileOperations files) {
        this.path = path.toAbsolutePath().normalize();
        this.documents = new AtomicDocumentStore<>(this.path, WaitingConfigCodec.MAX_BYTES, WaitingConfigCodec::decode, files);
    }

    public Optional<Snapshot<WaitingConfigurationDocument>> open() throws IOException {
        var existing = documents.readBytes();
        if (existing.isEmpty()) {
            confirmAbsent();
            return Optional.empty();
        }

        var bytes = existing.orElseThrow();
        var json = StrictJson.parse(bytes);
        if (json.has("schema")) {
            var current = AtomicDocumentStore.snapshot(bytes, WaitingConfigCodec.decode(json));
            return Optional.of(requireCommitted(reconcile(prepareVerification(current))));
        }

        var migrated = new WaitingConfigurationDocument(WaitingConfigurationDocument.CURRENT_SCHEMA,
            UUID.nameUUIDFromBytes(bytes), 0, LegacyWaitingConfigDecoder.decode(json), null, null);
        var legacy = AtomicDocumentStore.snapshot(bytes, migrated);
        documents.retainBackup(path.resolveSibling(path.getFileName() + ".legacy-" + legacy.sha256() + ".json"), bytes);
        var attempt = prepare(Optional.of(legacy), migrated);
        var result = write(attempt);
        if (result instanceof DurableWriteResult.Unresolved<?>) result = reconcile(attempt);
        return Optional.of(requireCommitted(result));
    }

    public static WaitingConfigurationDocument defaults() {
        return new WaitingConfigurationDocument(WaitingConfigurationDocument.CURRENT_SCHEMA, UUID.randomUUID(), 0,
            LegacyWaitingConfigDecoder.defaults(), null, null);
    }

    public Attempt<WaitingConfigurationDocument> prepare(Optional<Snapshot<WaitingConfigurationDocument>> prior,
            WaitingConfigurationDocument candidate) throws IOException {
        UUID operation = candidate.operationId() == null ? candidate.commitId() : candidate.operationId();
        return documents.prepare("waiting-config", operation, prior, WaitingConfigCodec.encode(candidate));
    }

    public DurableWriteResult<Snapshot<WaitingConfigurationDocument>> write(Attempt<WaitingConfigurationDocument> attempt) {
        return documents.write(attempt);
    }

    public DurableWriteResult<Snapshot<WaitingConfigurationDocument>> reconcile(Attempt<WaitingConfigurationDocument> attempt) {
        return documents.reconcile(attempt);
    }

    public Optional<Snapshot<WaitingConfigurationDocument>> reload(Optional<Snapshot<WaitingConfigurationDocument>> prior)
            throws IOException {
        var observed = documents.read();
        if (observed.isEmpty()) {
            if (prior.isPresent()) throw new IOException("Waiting configuration disappeared: " + path);
            confirmAbsent();
            return Optional.empty();
        }

        var current = observed.orElseThrow();
        if (prior.isPresent()) {
            var saved = prior.orElseThrow();
            if (!saved.sha256().equals(current.sha256())
                    && (saved.value().commitId().equals(current.value().commitId())
                        || saved.value().revision() >= current.value().revision())) {
                throw new IOException("External waiting configuration must have a new commit ID and a higher revision");
            }
        }

        return Optional.of(requireCommitted(reconcile(prepareVerification(current))));
    }

    public Attempt<WaitingConfigurationDocument> prepareVerification(Snapshot<WaitingConfigurationDocument> current)
            throws IOException {
        return documents.prepare("waiting-config", current.value().commitId(), Optional.of(current), current.bytes());
    }

    private void confirmAbsent() throws IOException {
        if (AtomicDocumentStore.readBytes(path.resolveSibling(path.getFileName() + ".previous"), WaitingConfigCodec.MAX_BYTES)
                .isPresent()) {
            throw new IOException("Waiting configuration is missing with a previous document present: " + path);
        }
    }

    private static Snapshot<WaitingConfigurationDocument> requireCommitted(
            DurableWriteResult<Snapshot<WaitingConfigurationDocument>> result) throws IOException {
        result.warnings().forEach(warning -> System.getLogger(DedicatedWaitingConfigStore.class.getName())
            .log(System.Logger.Level.WARNING, warning.operation(), warning.cause()));
        return switch (result) {
            case DurableWriteResult.Committed<Snapshot<WaitingConfigurationDocument>> committed -> committed.value();
            case DurableWriteResult.NotCommitted<Snapshot<WaitingConfigurationDocument>> rejected -> throw rejected.cause();
            case DurableWriteResult.Unresolved<Snapshot<WaitingConfigurationDocument>> uncertain -> throw uncertain.cause();
        };
    }
}
