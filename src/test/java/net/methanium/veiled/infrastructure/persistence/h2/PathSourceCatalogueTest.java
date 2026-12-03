package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.fixtures.MapFixtures.map;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.DeletionRecoveryReport.Blocker;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.publication.PublicationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PathSourceCatalogueTest {
    @TempDir Path root;

    @Test
    void opensHealthyAndDamagedHeadsIndependentlyAndDiscardsStaleOpens() throws Exception {
        Path directory = root.resolve("path-source");
        var storage = PathSourceStorage.openCatalogue(directory, 2, 4);
        var healthy = map("healthy", 2);
        var damaged = map("damaged", 2);
        UUID first;
        UUID bad;
        try {
            first = publishDefinition(storage, healthy, null);
            bad = publishDefinition(storage, damaged, null);
            var manifest = storage.publications().committedManifest(bad).orElseThrow();
            var digest = manifest.artifacts().get(PublicationRepository.ArtifactKind.MAP_DEFINITION).blob().digest();
            var blob = new PublicationFiles(directory.resolve("database/publication-blobs")).path(digest);
            Files.delete(blob);
        } finally {
            storage.close().join();
        }

        reopenCatalogue(directory, (reopened, maps) -> {
            assertTrue(maps.all().isEmpty());
            assertEquals(2, maps.sourceCatalogueEntries().size());
            assertTrue(maps.hasKnownId("healthy"));
            assertTrue(maps.hasKnownId("damaged"));
            var selected = maps.sourceCatalogueEntry("healthy").orElseThrow().identity();
            assertEquals(first, selected.operationId());

            assertTrue(maps.setPublicationVerificationInProgress(selected, true));
            var other = new PathSourceStorage.PublicationIdentity(selected.name(), UUID.randomUUID(), selected.source());
            assertFalse(maps.setPublicationVerificationInProgress(other, false));
            assertEquals(PathSourceStorage.Availability.VERIFYING, maps.sourceCatalogueEntry("healthy").orElseThrow().availability());
            assertTrue(maps.setPublicationVerificationInProgress(selected, false));
            assertEquals(PathSourceStorage.Availability.UNVERIFIED, maps.sourceCatalogueEntry("healthy").orElseThrow().availability());

            var goodResult = reopened.verifyPublication(selected);
            assertTrue(maps.settlePublicationVerification(selected, goodResult));
            assertFalse(maps.setPublicationVerificationInProgress(selected, false));
            assertEquals(List.of(healthy), maps.all());

            var broken = maps.sourceCatalogueEntry("damaged").orElseThrow().identity();
            assertEquals(bad, broken.operationId());
            assertTrue(maps.settlePublicationVerification(broken, reopened.verifyPublication(broken)));
            assertFalse(maps.setPublicationVerificationInProgress(broken, false));
            assertEquals(PathSourceStorage.Availability.UNAVAILABLE, maps.sourceCatalogueEntry("damaged").orElseThrow().availability());
            assertFalse(maps.sourceCatalogueEntry("damaged").orElseThrow().diagnostic().isBlank());
            assertNull(maps.get("damaged"));
            assertTrue(maps.hasKnownId("damaged"));
            assertEquals(Blocker.MAP_METADATA, maps.templateDeletionBlocker("unrelated", null));
            assertFalse(maps.templateUsedByOtherMap("unrelated", "healthy"));

            var stale = reopened.verifyPublication(selected);
            var replacement = map("healthy", 3);
            var next = publishDefinition(reopened, replacement, first);
            assertFalse(maps.settlePublicationVerification(selected, stale));
            assertThrows(IllegalStateException.class, stale.publication().cartography()::retain);
            var current = reopened.publications().committedManifest(next).orElseThrow().intent();
            maps.installPersisted(new MapRepository.PersistedDefinition(replacement, false, next, current.source()));
            assertFalse(maps.setPublicationVerificationInProgress(selected, false));
            assertEquals(next, maps.sourceCatalogueEntry("healthy").orElseThrow().identity().operationId());

            var latest = maps.sourceCatalogueEntry("healthy").orElseThrow().identity();
            var retiring = reopened.verifyPublication(latest);
            var retirement = maps.prepareRetirement("healthy");
            maps.persistRetirement(retirement);
            maps.installRetirement(retirement);
            assertFalse(maps.settlePublicationVerification(latest, retiring));
            assertThrows(IllegalStateException.class, retiring.publication().cartography()::retain);
            assertTrue(maps.sourceCatalogueEntry("healthy").isEmpty());
        });
    }

    @Test
    void schemaMigrationRejectsMissingManifestForNamedNativeHead() throws Exception {
        Path directory = root.resolve("path-source");
        Path database = Files.createDirectories(directory.resolve("database"));
        try (var predecessor = H2SourceDatabase.create(database, 2, 1)) {
            assertEquals(1, predecessor.sourceSchemaVersion());
        }

        var selected = SourceSchemaMigration.activate(directory, UUID.randomUUID(), 2);
        var storage = PathSourceStorage.openCatalogue(directory, 2, 4);
        UUID publication;
        try {
            publication = publishDefinition(storage, map("named_native", 2), null);
        } finally {
            storage.close().join();
        }

        Path selectedDatabase = directory.resolve("generations").resolve(selected.generation()).resolve("database");
        try (var predecessor = H2SourceDatabase.open(selectedDatabase, 2)) {
            predecessor.read(connection -> {
                try (var statement = connection.createStatement()) {
                    // Simulate an interrupted or inconsistent external restore without changing the registered schema.
                    statement.execute("SET REFERENTIAL_INTEGRITY FALSE");
                    try {
                        assertEquals(1, Jdbc.update(connection,
                            "DELETE FROM publication_manifest WHERE publication_id = ?", publication));
                    } finally {
                        statement.execute("SET REFERENTIAL_INTEGRITY TRUE");
                    }
                }
                return null;
            });
        }

        Path selector = directory.resolve("selected.json");
        String selection = Files.readString(selector);
        var operation = UUID.randomUUID();
        var failure = assertThrows(SQLException.class, () -> SourceSchemaMigration.activate(directory, operation));
        assertTrue(failure.getMessage().contains("Missing committed publication manifest"), failure::getMessage);
        assertEquals(selection, Files.readString(selector));
        assertFalse(Files.exists(directory.resolve("generations").resolve("source-schema-" + operation)));
    }

    @Test
    void resolvesExactTemplateReferencesWithoutAdoptingUnusablePublications() throws Exception {
        Path directory = root.resolve("path-source");
        var retired = map("retired", 2);
        var damaged = map("damaged", 2);
        seedRetiredAndDamagedMaps(directory, retired, damaged);

        reopenCatalogue(directory, (reopened, maps) -> {
            assertEquals(Blocker.MAP_METADATA, maps.templateDeletionBlocker("unrelated", null));
            assertTrue(maps.sourceCatalogueEntry(retired.id()).isEmpty());
            var entries = maps.sourceVerificationEntries();
            assertEquals(2, entries.size());
            for (var entry : entries) {
                var identity = entry.identity();
                var result = reopened.verifyPublication(identity);
                assertNull(result.publication());
                assertEquals(identity.name(), result.templateId());
                maps.settlePublicationVerification(identity, result);
            }

            assertNull(maps.templateDeletionBlocker("unrelated", null));
            assertEquals(Blocker.TEMPLATE_REFERENCE, maps.templateDeletionBlocker(retired.worldTemplateId(), null));
            assertEquals(Blocker.TEMPLATE_REFERENCE, maps.templateDeletionBlocker(damaged.worldTemplateId(), null));
            assertTrue(maps.sourceCatalogueEntry(retired.id()).isEmpty());
            assertEquals(PathSourceStorage.Availability.UNAVAILABLE, maps.sourceCatalogueEntry(damaged.id()).orElseThrow().availability());
            assertEquals(List.of(damaged.id()), maps.sourceVerificationEntries().stream().map(entry -> entry.identity().name()).toList());
            assertTrue(maps.all().isEmpty());
        });
    }

    private void seedRetiredAndDamagedMaps(Path directory, MapDefinition retired, MapDefinition damaged) throws Exception {
        var storage = PathSourceStorage.openCatalogue(directory, 2, 4);
        try {
            var retiredId = publishDefinition(storage, retired, null);
            var retiredSource = storage.publications().committedManifest(retiredId).orElseThrow().intent().source();
            storage.adoptPublication(retired, retiredId, retiredSource);
            var retirement = storage.retirement(retired.id());
            storage.persistRetirement(retirement);
            storage.adoptRetirement(retirement);

            var acoustic = root.resolve("acoustic.bin");
            Files.writeString(acoustic, "damaged acoustic fixture");
            var damagedId = publishDefinition(storage, damaged, null, acoustic);
            var manifest = storage.publications().committedManifest(damagedId).orElseThrow();
            var digest = manifest.artifacts().get(PublicationRepository.ArtifactKind.ACOUSTIC).blob().digest();
            Files.delete(new PublicationFiles(directory.resolve("database/publication-blobs")).path(digest));
        } finally {
            storage.close().join();
        }
    }

    @FunctionalInterface
    private interface RestartedCatalogue {
        void verify(PathSourceStorage storage, MapRepository maps) throws Exception;
    }

    private void reopenCatalogue(Path directory, RestartedCatalogue verification) throws Exception {
        var storage = PathSourceStorage.openCatalogue(directory, 2, 4);
        try {
            var maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService(), storage);
            verification.verify(storage, maps);
        } finally {
            storage.close().join();
        }
    }

    private static UUID publishDefinition(PathSourceStorage storage, MapDefinition map, UUID expected) throws Exception {
        return publishDefinition(storage, map, expected, null);
    }

    private static UUID publishDefinition(PathSourceStorage storage, MapDefinition map, UUID expected, Path acoustic) throws Exception {
        var repository = storage.publications();
        var acousticContract = new PublicationRepository.Compatibility(1, "test-acoustic",
            new PublicationRepository.Digest("b".repeat(64)), "test-acoustic");
        var contracts = new EnumMap<PublicationRepository.ArtifactKind, PublicationRepository.Compatibility>(
            PublicationRepository.ArtifactKind.class);
        contracts.put(PublicationRepository.ArtifactKind.MAP_DEFINITION, MapDefinitionPublication.compatibility(map));
        if (acoustic != null) contracts.put(PublicationRepository.ArtifactKind.ACOUSTIC, acousticContract);
        var intent = new PublicationRepository.Intent(UUID.randomUUID(), UUID.randomUUID(), storage.ensureSource(map),
            new PublicationRepository.Digest("a".repeat(64)), Optional.ofNullable(expected), PublicationRepository.Policy.CURRENT_DRAFT,
            contracts);
        repository.begin(intent);
        MapDefinitionPublication.install(repository, intent, map);
        if (acoustic != null) {
            repository.install(intent, PublicationRepository.ArtifactKind.ACOUSTIC, acoustic, path -> {
                var digest = new PublicationRepository.Digest(PackageHashes.sha256(path));
                var blob = new PublicationRepository.Blob(digest, Files.size(path), "application/octet-stream");
                return new PublicationRepository.ValidatedArtifact(blob, acousticContract, digest);
            });
        }
        var attempt = assertInstanceOf(PublicationRepository.Confirmed.class, repository.publish(intent));
        assertEquals(PublicationRepository.State.COMMITTED, attempt.outcome().state());
        return intent.id();
    }
}
