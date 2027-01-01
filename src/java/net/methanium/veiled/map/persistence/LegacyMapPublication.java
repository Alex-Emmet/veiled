package net.methanium.veiled.map.persistence;

import static net.methanium.veiled.map.publication.PublicationRepository.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionFile;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationReceipt;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRequirements;

public final class LegacyMapPublication {
    private LegacyMapPublication() {}

    public static UUID install(PublicationRepository repository, Revision source, Path metadata,
            Path worlds, Path generation, UUID operation, UUID actor) throws IOException, SQLException {
        var definition = MapDefinitionPublication.decode(metadata, metadata.getParent().getFileName().toString());
        String template = definition.worldTemplateId();
        long revision = definition.artifactRevision();
        var cancellation = new IoCancellation();
        var templates = WorldTemplateStore.readOnly(worlds.resolve("templates"));
        var acoustics = AcousticArtifactStore.readOnly(worlds.resolve("acoustics"));
        var navigation = acoustics.navigationArtifacts();
        var navInput = NavigationValidationInput.from(definition);
        var navFile = navigation.path(template, revision);
        boolean navRequired = definition.kind() == MapKind.LOBBY || navInput.hasPaths();
        var nav = navRequired || !Files.notExists(navFile, LinkOption.NOFOLLOW_LINKS)
            ? navigation.validate(template, revision, navInput, cancellation::check) : null;
        var requirements = new PublicationRequirements(true, navRequired, true);
        var binding = MapSaveTransaction.acousticBinding(definition, operation, source.ordinal(), requirements);
        var acoustic = acoustics.validate(binding, cancellation);
        Path snapshot = Files.createTempFile(generation, ".legacy-world-", ".tmp");
        try {
            PublishedWorldSnapshot.capture(snapshot, templates.revisionPath(template, revision),
                templates.matchVariants().revisionPath(template, revision), template, revision, cancellation);
            var worldDigest = new Digest(PackageHashes.sha256(snapshot));
            var worldContract = PublishedWorldSnapshot.compatibility(template, revision, worldDigest);
            var navContract = nav == null ? null
                : NavigationValidationReceipt.publicationCompatibility(navInput);
            var artifacts = MapPublicationArtifacts.forMap(definition, worldContract,
                AcousticArtifactStore.publicationCompatibility(acoustic.format(), binding), navRequired, navContract, null);
            var intent = new Intent(operation, actor, source, worldDigest, Optional.empty(), Policy.HISTORICAL,
                artifacts.required(), artifacts.optional());
            if (repository.begin(intent).state() == State.PENDING) {
                MapDefinitionPublication.install(repository, intent, definition);
                repository.install(intent, ArtifactKind.MATCH_TEMPLATE, snapshot, persisted -> {
                    var artifact = PublishedWorldSnapshot.validator(template, revision, worldDigest, cancellation).verify(persisted);
                    if (!worldDigest.equals(artifact.blob().digest())) throw new IOException("World snapshot changed during import");
                    return artifact;
                });
                acoustics.installPublication(repository, intent, acoustics.path(template, revision), binding, cancellation);
                if (nav != null) {
                    repository.install(intent, ArtifactKind.NAVIGATION, navFile, persisted -> new ValidatedArtifact(
                        new Blob(new Digest(nav.contentHash()), nav.encodedBytes(), "application/vnd.veiled.navigation"),
                        intent.compatibility(ArtifactKind.NAVIGATION),
                        net.methanium.veiled.map.publication.PublicationReceiptBinding.digest(
                            DirectionFile.SEMANTICS, Long.toString(revision))));
                }
                var attempt = repository.publish(intent);
                if (attempt instanceof Uncertain uncertain) {
                    throw new IOException("Legacy publication needs settlement. Rerun activation.", uncertain.failure());
                }
            }

            var checked = repository.head(source.mapId()).orElseThrow(() -> new IOException("Legacy publication did not commit"));
            var manifest = checked.manifest();
            try (var opened = MapDefinitionPublication.open(repository, checked, definition.id())) {
                if (!manifest.intent().equals(intent) || !definition.equals(opened.definition())
                        || !manifest.artifacts().get(ArtifactKind.MATCH_TEMPLATE).blob().digest().equals(worldDigest)
                        || !manifest.artifacts().get(ArtifactKind.ACOUSTIC).blob().digest().hex().equals(acoustic.sha256())
                        || nav != null && !manifest.artifacts().get(ArtifactKind.NAVIGATION).blob().digest().hex().equals(nav.contentHash())) {
                    throw new IOException("Legacy release differs from the checked publication " + definition.id());
                }
            }
            return operation;
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }
}
