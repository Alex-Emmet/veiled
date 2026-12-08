package net.methanium.veiled.map.publication;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;

public interface PublicationRepository {
    enum ArtifactKind { ACOUSTIC, NAVIGATION, MATCH_TEMPLATE, MAP_DEFINITION, RUNTIME_PREP, OPTICAL }
    enum Policy { CURRENT_DRAFT, HISTORICAL }
    enum State { PENDING, COMMITTED, HEAD_CONFLICT, SOURCE_CONFLICT, CANCELLED }

    record Digest(String hex) {
        public Digest {
            if (hex == null || !hex.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid SHA-256 digest");
        }
    }

    record Blob(Digest digest, long byteLength, String mediaKind) {
        public Blob {
            Objects.requireNonNull(digest);
            if (byteLength <= 0) throw new IllegalArgumentException("Invalid blob length");
            requireIdentity(mediaKind);
        }
    }

    record Compatibility(int formatVersion, String compilerIdentity, Digest semanticDigest, String validatorIdentity) {
        public Compatibility {
            if (formatVersion < 1) throw new IllegalArgumentException("Invalid artifact format");
            requireIdentity(compilerIdentity);
            Objects.requireNonNull(semanticDigest);
            requireIdentity(validatorIdentity);
        }
    }

    record Intent(UUID id, UUID actor, Revision source, Digest worldSnapshot, Optional<UUID> expectedHead,
            Policy policy, Map<ArtifactKind, Compatibility> required, Map<ArtifactKind, Compatibility> optional) {
        public Intent(UUID id, UUID actor, Revision source, Digest worldSnapshot, Optional<UUID> expectedHead,
                Policy policy, Map<ArtifactKind, Compatibility> required) {
            this(id, actor, source, worldSnapshot, expectedHead, policy, required, Map.of());
        }

        public Intent {
            Objects.requireNonNull(id);
            Objects.requireNonNull(actor);
            Objects.requireNonNull(source);
            Objects.requireNonNull(worldSnapshot);
            Objects.requireNonNull(expectedHead);
            Objects.requireNonNull(policy);
            required = Map.copyOf(required);
            optional = Map.copyOf(optional);
            if (required.isEmpty() || !java.util.Collections.disjoint(required.keySet(), optional.keySet())) {
                throw new IllegalArgumentException("Invalid publication artifact requirements");
            }
        }

        public Compatibility compatibility(ArtifactKind kind) {
            return required.getOrDefault(kind, optional.get(kind));
        }
    }

    record ValidatedArtifact(Blob blob, Compatibility compatibility, Digest validationResult) {
        public ValidatedArtifact {
            Objects.requireNonNull(blob);
            Objects.requireNonNull(compatibility);
            Objects.requireNonNull(validationResult);
        }
    }

    record Receipt(Blob blob, Compatibility compatibility, Digest validationResult, Digest bindingDigest) {}

    record Manifest(Intent intent, Map<ArtifactKind, Receipt> artifacts) {
        public Manifest {
            artifacts = Map.copyOf(artifacts);
            if (!artifacts.keySet().containsAll(intent.required().keySet()) || !artifacts.entrySet().stream().allMatch(entry ->
                    entry.getValue().compatibility().equals(intent.compatibility(entry.getKey())))) {
                throw new IllegalArgumentException("Manifest does not satisfy the publication intent");
            }
        }
    }

    record Outcome(State state, Optional<UUID> observedHead, Revision observedDraft) {}

    sealed interface Attempt permits Confirmed, Uncertain {}
    record Confirmed(Outcome outcome, Optional<Exception> cleanupFailure) implements Attempt {}
    record Uncertain(UUID operationId, Throwable failure) implements Attempt {}

    record CheckedManifest(Manifest manifest, Optional<String> unavailableReason) {}
    record PendingPage(List<Intent> intents, Optional<UUID> scannedThrough, boolean exhausted) {
        public PendingPage { intents = List.copyOf(intents); }
    }

    interface PublicationLease extends AutoCloseable {
        CheckedManifest checked();
        InputStream open(ArtifactKind kind) throws IOException, SQLException;
        @Override void close();
    }

    @FunctionalInterface
    interface Validator {
        ValidatedArtifact verify(Path persistedBytes) throws IOException;
    }

    @FunctionalInterface
    interface ArtifactWriter {
        void encode(Path ownedFile) throws IOException;
    }

    default boolean supports(ArtifactKind kind) {
        return kind != ArtifactKind.RUNTIME_PREP && kind != ArtifactKind.OPTICAL;
    }

    Outcome begin(Intent intent) throws SQLException;
    void install(Intent intent, ArtifactKind kind, Path encoded, Validator validator) throws IOException, SQLException;
    void install(Intent intent, ArtifactKind kind, ArtifactWriter writer, Validator validator) throws IOException, SQLException;
    default Receipt reuse(Intent target, ArtifactKind kind, UUID publicationId) throws IOException, SQLException {
        return reuse(target, Set.of(kind), publicationId).get(kind);
    }
    Map<ArtifactKind, Receipt> reuse(Intent target, Set<ArtifactKind> kinds, UUID publicationId)
        throws IOException, SQLException;
    Map<ArtifactKind, Receipt> installedArtifacts(Intent intent) throws SQLException;
    Attempt publish(Intent intent) throws IOException, SQLException;
    Optional<Outcome> outcome(Intent intent) throws SQLException;
    PendingPage pending(UUID map, Optional<UUID> after, int max) throws SQLException;
    Outcome cancel(Intent intent) throws SQLException;
    Optional<UUID> headId(UUID map) throws SQLException;
    Optional<CheckedManifest> head(UUID map) throws IOException, SQLException;
    Optional<Manifest> committedManifest(UUID id) throws SQLException;
    Optional<CheckedManifest> manifest(UUID id) throws IOException, SQLException;
    PublicationLease leasePublication(UUID publicationId) throws IOException, SQLException;
    InputStream open(Blob blob) throws IOException, SQLException;

    private static void requireIdentity(String value) {
        if (value == null || value.isBlank() || value.length() > 128) {
            throw new IllegalArgumentException("Invalid publication identity");
        }
    }
}
