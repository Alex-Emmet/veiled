package net.methanium.veiled.server.lobby;

import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.infrastructure.persistence.StorageWarning;
import net.methanium.veiled.infrastructure.persistence.WriteIdentity;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

final class LobbyReleaseCommitter {
    interface FileOperations {
        default void linkNoReplace(Path staged, Path target) throws IOException { Files.createLink(target, staged); }
        default void forceFile(Path path) throws IOException { DurableFiles.forceFile(path); }
        default void forceDirectory(Path path) throws IOException { DurableFiles.forceDirectory(path); }
        default void deleteStaging(Path path) throws IOException { Files.deleteIfExists(path); }
    }

    record Attempt(WriteIdentity identity, LobbyReleaseCodec.Document candidate,
            Optional<LobbyReleaseCodec.Document> prior) {}

    private final LobbyReleaseStore store;
    private final FileOperations files;

    LobbyReleaseCommitter(LobbyReleaseStore store, FileOperations files) {
        this.store = store;
        this.files = files;
    }

    Attempt prepare(UUID operationId, LobbyReleaseCodec.Document candidate) throws IOException {
        var id = candidate.release().releaseId();
        var prior = observe(id);
        if (prior.isEmpty()) store.inventory().requireUnarchivedId(id);
        return new Attempt(new WriteIdentity("lobby-release:" + id, operationId,
            candidate.identity().releaseManifestSha256(), prior.map(document -> document.identity().releaseManifestSha256())),
            candidate, prior);
    }

    DurableWriteResult<LobbyReleaseCodec.Document> seal(Attempt attempt) {
        var requested = attempt.candidate();
        var target = store.path(requested.release().releaseId());
        if (attempt.prior().isPresent()) return reconcile(attempt, null);

        Path staged = null;
        DurableWriteResult<LobbyReleaseCodec.Document> result;
        boolean linkAttempted = false;
        try {
            staged = Files.createTempFile(target.getParent(), ".release-", ".staged");
            Files.write(staged, requested.bytes(), StandardOpenOption.WRITE);
            files.forceFile(staged);
            linkAttempted = true;
            files.linkNoReplace(staged, target);
            result = reconcile(attempt, null);
        } catch (IOException | UnsupportedOperationException failure) {
            var cause = failure instanceof IOException storage ? storage : new IOException("Filesystem cannot seal immutable releases", failure);
            result = linkAttempted ? reconcile(attempt, cause) : new DurableWriteResult.NotCommitted<>(
                attempt.prior(), cause, List.of());
        }

        if (staged != null) {
            try {
                files.deleteStaging(staged);
            } catch (IOException failure) {
                result = warn(result, new StorageWarning("lobby-release-staging", failure));
            }
        }
        return result;
    }

    DurableWriteResult<LobbyReleaseCodec.Document> reconcile(Attempt attempt, IOException mutationFailure) {
        String id = attempt.candidate().release().releaseId();
        try {
            var observed = observe(id);
            if (observed.isEmpty()) {
                if (attempt.prior().isPresent() || mutationFailure == null) {
                    throw new IOException("Lobby release disappeared unexpectedly: " + id);
                }
                files.forceDirectory(store.path(id).getParent());
                return new DurableWriteResult.NotCommitted<>(observed, mutationFailure, List.of());
            }

            var document = observed.orElseThrow();
            var prior = attempt.prior().map(LobbyReleaseCodec.Document::identity);
            boolean exactPrior = prior.filter(document.identity()::equals).isPresent();
            boolean exactCandidate = document.identity().equals(attempt.candidate().identity());
            if (!exactPrior && !exactCandidate) throw new IOException("Unexpected lobby release identity: " + id);

            boolean accepted = exactCandidate || LobbyReleaseCodec.sameSealedContent(document, attempt.candidate());
            if (accepted) store.verify(document.release());

            Path target = store.path(id);
            files.forceFile(target);
            files.forceDirectory(target.getParent());
            if (!store.readDocument(id).identity().equals(document.identity())) {
                throw new IOException("Lobby release changed during its durability barriers: " + id);
            }
            return accepted
                ? new DurableWriteResult.Committed<>(document, List.of())
                : new DurableWriteResult.NotCommitted<>(observed, new FileAlreadyExistsException(target.toString()), List.of());
        } catch (IOException | IllegalStateException failure) {
            if (mutationFailure != null && mutationFailure != failure) failure.addSuppressed(mutationFailure);
            var cause = failure instanceof IOException storage ? storage : new IOException("Could not verify the sealed release", failure);
            return new DurableWriteResult.Unresolved<>(attempt.identity(), cause, List.of());
        }
    }

    private Optional<LobbyReleaseCodec.Document> observe(String id) throws IOException {
        try {
            return Optional.of(store.readDocument(id));
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        }
    }

    private static <T> DurableWriteResult<T> warn(DurableWriteResult<T> result, StorageWarning warning) {
        var warnings = new ArrayList<>(result.warnings());
        warnings.add(warning);
        return switch (result) {
            case DurableWriteResult.Committed<T> committed -> new DurableWriteResult.Committed<>(committed.value(), warnings);
            case DurableWriteResult.NotCommitted<T> rejected -> new DurableWriteResult.NotCommitted<>(rejected.retained(), rejected.cause(), warnings);
            case DurableWriteResult.Unresolved<T> unresolved -> new DurableWriteResult.Unresolved<>(unresolved.attempt(), unresolved.cause(), warnings);
        };
    }
}
