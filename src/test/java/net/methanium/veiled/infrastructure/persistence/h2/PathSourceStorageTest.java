package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.fixtures.MapFixtures.largeCartography;
import static net.methanium.veiled.map.fixtures.MapFixtures.map;
import static net.methanium.veiled.map.persistence.PathSourceRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorAction.CreatePathPoint;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticValidationReceipt;
import net.methanium.veiled.infrastructure.persistence.DraftCheckpointStaging;
import net.methanium.veiled.infrastructure.persistence.h2.SourceEdits.PreparedDraftCheckpoint;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.TemplateManifest;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.persistence.MapSaveTransaction;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.persistence.MapStorageException;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.publication.PublicationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PathSourceStorageTest {
    @TempDir Path root;

    @Test
    void opensTheDefaultDatabaseWithoutSelectingLegacyMaps() throws Exception {
        Path storage = root.resolve("path-source");
        var opened = PathSourceStorage.open(storage, 1, 4);
        try {
            assertTrue(opened.head("village").isEmpty());
            assertTrue(Files.isRegularFile(storage.resolve("database/map-source.mv.db")));
        } finally {
            opened.close().join();
        }
        var reopened = PathSourceStorage.open(storage, 1, 4);
        reopened.close().join();
    }

    @Test
    void firstDraftCheckpointPersistsNamedSourceWithoutLegacyMetadataAndReopens() throws Exception {
        Path storage = root.resolve("path-source");
        Path legacy = root.resolve("maps");
        var definition = map("village", 1).withCartography(largeCartography());
        Revision revision;
        var validation = new MapValidationService();
        var source = PathSourceStorage.open(storage, 1, 4);
        try {
            var maps = new MapRepository(new MapStore(legacy), validation, source);
            maps.saveDraft(definition);
            revision = maps.pathSourceHead("village").orElseThrow();
            assertEquals(definition, maps.getEditable("village"));
            assertFalse(Files.exists(legacy.resolve("village/draft.json")));
        } finally {
            source.close().join();
        }

        source = PathSourceStorage.open(storage, 1, 4);
        try {
            var maps = new MapRepository(new MapStore(legacy), validation, source);
            assertEquals(definition, maps.getEditable("village"));
            assertEquals(revision, maps.pathSourceHead("village").orElseThrow());
        } finally {
            source.close().join();
        }
    }

    @Test
    void activatesCheckedLegacyReleaseRecoversInterruptedSelectionAndKeepsLaterWrites() throws Exception {
        Path storage = root.resolve("path-source");
        Path legacy = root.resolve("maps");
        Path worlds = root.resolve("worlds");
        Path transactions = root.resolve("map-transactions");
        var definition = map("village", 2);
        var legacyMaps = new MapStore(legacy);
        legacyMaps.save(definition);
        var draft = MapDraft.from(definition);
        var draftPoint = new PathPoint(new UUID(8, 2), 0, 64, 0);
        draft.setPaths(new PathNetworkDefinition(List.of(draftPoint), List.of(), List.of()));
        var draftDefinition = draft.build(3L).withArtifactRevision(2);
        legacyMaps.saveDraft(draftDefinition);
        Path metadata = legacy.resolve("village/map.json");
        var original = PackageHashes.sha256(metadata);
        var templates = new WorldTemplateStore(worlds.resolve("templates"));
        for (var store : List.of(templates, templates.matchVariants())) {
            var revision = store.revisionPath("village", 2);
            Files.createDirectories(revision.resolve("dimension/region"));
            Files.writeString(revision.resolve("dimension/region/r.0.0.mca"), "test world bytes");
            Files.writeString(revision.resolve("stem"), "minecraft:overworld");
            TemplateManifest.write(revision, "village", 2, "minecraft:overworld");
        }
        var acoustics = new AcousticArtifactStore(worlds.resolve("acoustics"));
        var acoustic = acoustics.stagePaged(new AcousticValidationReceipt.Binding(
                new UUID(8, 0), "village", 2, 2, "", false, true),
            new PagedAcousticFile.Descriptor("village", 2, new AcousticBounds(0, 16, 0, 12, 0, 16), 0, 0, false, true),
            java.util.Collections.emptyIterator(), new IoCancellation());
        DurableFiles.replace(acoustic, acoustics.path("village", 2));

        Path generations = Files.createDirectories(storage.resolve("generations"));
        Path staged = generations.resolve("initial");
        StagedPathSourceImport.stage(legacy, staged);
        Files.writeString(metadata, Files.readString(metadata) + "\n");
        assertThrows(IOException.class, () -> SourceGenerationActivation.activate(legacy, storage, "initial", worlds, transactions));
        assertFalse(Files.exists(storage.resolve("selected.json")));
        byte[] changed = Files.readAllBytes(metadata);
        Files.write(metadata, java.util.Arrays.copyOf(changed, changed.length - 1));
        assertEquals(original, PackageHashes.sha256(metadata));

        Path acousticFile = acoustics.path("village", 2);
        byte[] verifiedAcoustic = Files.readAllBytes(acousticFile);
        Files.writeString(acousticFile, "invalid fixture");
        assertThrows(IOException.class, () -> SourceGenerationActivation.activate(legacy, storage, "initial", worlds, transactions));
        assertFalse(Files.exists(storage.resolve("selected.json")));
        Files.write(acousticFile, verifiedAcoustic);

        Path selector = SourceGenerationActivation.activate(legacy, storage, "initial", worlds, transactions);
        Files.delete(selector);
        assertThrows(IOException.class, () -> PathSourceStorage.openCatalogue(storage, 1, 4));
        Files.delete(storage.resolve("activation.json"));
        assertThrows(IOException.class, () -> PathSourceStorage.openCatalogue(storage, 1, 4));
        assertEquals(selector, SourceGenerationActivation.activate(legacy, storage, "initial", worlds, transactions));
        Revision committed;
        Edit originalEdit;
        UUID publication;
        var source = PathSourceStorage.open(storage, 1, 4);
        try {
            assertThrows(IOException.class, () -> SourceGenerationActivation.activate(legacy, storage, "initial", worlds, transactions));
            var checked = source.published("village").orElseThrow();
            assertEquals(definition, checked.definition());
            publication = checked.operationId();
            var manifest = source.publications().manifest(publication).orElseThrow();
            try (var published = source.pin(manifest.manifest().intent().source());
                    var working = source.pin(source.head("village").orElseThrow())) {
                assertTrue(published.point(draftPoint.id()).isEmpty());
                assertEquals(Optional.of(draftPoint), working.point(draftPoint.id()));
            }
            var acousticBlob = manifest.manifest().artifacts().get(PublicationRepository.ArtifactKind.ACOUSTIC).blob();
            assertEquals(PackageHashes.sha256(acoustics.path("village", 2)), acousticBlob.digest().hex());
            assertTrue(manifest.unavailableReason().isEmpty());
            originalEdit = place(source.head("village").orElseThrow(), new UUID(8, 1));
            var attempt = source.edit("village", originalEdit, 1).completion().join();
            committed = assertInstanceOf(Confirmed.class, attempt).outcome().committed().orElseThrow();
        } finally {
            source.close().join();
        }

        for (int restart = 0; restart < 2; restart++) {
            source = PathSourceStorage.open(storage, 1, 4);
            try {
                assertEquals(committed, source.head("village").orElseThrow());
                assertEquals(publication, source.published("village").orElseThrow().operationId());
                var maps = new MapRepository(new MapStore(legacy), new MapValidationService(), source);
                assertEquals(definition, maps.require("village"));
                assertEquals(draftDefinition, maps.requireEditable("village"));
                assertEquals(committed, source.outcome("village", originalEdit).completion().join().orElseThrow().committed().orElseThrow());
            } finally {
                source.close().join();
            }
        }
        var database = staged.resolve("database");
        PublicationRepository.Digest digest;
        try (var db = H2SourceDatabase.open(database, 1)) {
            digest = db.publications().committedManifest(publication).orElseThrow()
                .artifacts().get(PublicationRepository.ArtifactKind.MAP_DEFINITION).blob().digest();
        }
        Path blob = new PublicationFiles(database.resolve("publication-blobs")).path(digest);
        byte[] intact = Files.readAllBytes(blob);
        Files.writeString(blob, "damaged definition");
        assertThrows(IOException.class, () -> PathSourceStorage.open(storage, 1, 4));
        source = PathSourceStorage.openCatalogue(storage, 1, 4);
        try {
            var maps = new MapRepository(new MapStore(legacy), new MapValidationService(), source);
            var entry = maps.sourceCatalogueEntry("village").orElseThrow();
            assertEquals(publication, entry.identity().operationId());
            assertEquals(PathSourceStorage.Availability.UNVERIFIED, entry.availability());
            assertNull(maps.get("village"));
            var result = source.verifyPublication(entry.identity());
            assertTrue(source.settleVerification(entry.identity(), result));
            assertEquals(PathSourceStorage.Availability.UNAVAILABLE, source.catalogueEntry("village").orElseThrow().availability());
            assertNotNull(result.diagnostic());
            assertEquals(draftDefinition, maps.getEditable("village"));
            assertEquals(publication, maps.prepareRetirement("village").publication());
        } finally {
            source.close().join();
        }
        Files.write(blob, intact);
        try (var db = H2SourceDatabase.open(database, 1)) {
            db.read(connection -> Jdbc.update(connection, "DELETE FROM publication_head WHERE publication_id = ?", publication));
        }
        var missing = assertThrows(IOException.class, () -> PathSourceStorage.openCatalogue(storage, 1, 4));
        assertEquals("Missing publication head for village", missing.getMessage());
        try (var db = H2SourceDatabase.open(database, 1)) {
            db.read(connection -> Jdbc.update(connection, "INSERT INTO publication_head VALUES (?, ?)", committed.mapId(), publication));
        }
        UUID migration = UUID.randomUUID();
        var preparedMigration = NativeMigrationPreparation.prepare(storage, migration, "native");
        assertTrue(preparedMigration.predecessor().legacyActivated());
        NativeGenerationMigration.activate(storage, migration);
        source = PathSourceStorage.open(storage, 1, 4);
        try {
            assertTrue(source.activated());
            assertTrue(source.imported("village"));
            assertEquals(publication, source.published("village").orElseThrow().operationId());
            assertEquals(committed, source.outcome("village", originalEdit).completion().join().orElseThrow().committed().orElseThrow());
            var maps = new MapRepository(new MapStore(legacy), new MapValidationService(), source);
            var expected = maps.prepareRetirement("village");
            var stale = new PathSourceStorage.Retirement(expected.name(), originalEdit.expected(), expected.publication(),
                expected.metadataRevision());
            assertThrows(MapStorageException.class, () -> maps.persistRetirement(stale));
            assertEquals(List.of(definition), List.copyOf(maps.all()));
            var repository = assertInstanceOf(H2PublicationRepository.class, source.publications());
            var manifest = repository.manifest(publication).orElseThrow().manifest();
            var read = new Allowance(10, 8192, 100);
            try (var pin = source.pin(committed); var current = source.current(committed)) {
                maps.persistRetirement(expected);
                assertEquals(draftDefinition, maps.getEditable("village"));
                assertTrue(source.publications().head(committed.mapId()).isEmpty());
                assertThrows(RepositoryFailure.class, () -> current.points(-1, read));
                assertFalse(pin.points(-1, read).values().isEmpty());
                for (var receipt : manifest.artifacts().values()) {
                    assertFalse(repository.collect(receipt.blob().digest()));
                }
            }
        } finally {
            source.close().join();
        }

        source = PathSourceStorage.open(storage, 1, 4);
        try {
            var maps = new MapRepository(new MapStore(legacy), new MapValidationService(), source);
            assertTrue(maps.isRetired("village"));
            assertTrue(maps.hasKnownId("village"));
            assertTrue(maps.referencesTemplate(definition.worldTemplateId()));
            assertTrue(maps.all().isEmpty());
            assertTrue(maps.editableMaps().isEmpty());
            assertNull(maps.get("village"));
            assertNull(maps.getDraft("village"));
            assertTrue(maps.pathSourceHead("village").isEmpty());
            assertEquals(definition, source.persistedPublication("village").orElseThrow());
            try (var persisted = source.openPersistedDraft("village").orElseThrow()) {
                assertEquals(draftDefinition, persisted.definition());
            }
            assertTrue(source.publications().manifest(publication).orElseThrow().unavailableReason().isEmpty());
            try (var pin = source.pin(committed)) {
                assertFalse(pin.points(-1, new Allowance(10, 8192, 100)).values().isEmpty());
            }
            assertEquals(committed, source.outcome("village", originalEdit).completion().join().orElseThrow().committed().orElseThrow());
            var late = source.edit("village", place(committed, new UUID(8, 2)), 1).completion().join();
            assertEquals(OutcomeKind.HEAD_CONFLICT, assertInstanceOf(Confirmed.class, late).outcome().kind());
        } finally {
            source.close().join();
        }
        assertEquals(original, PackageHashes.sha256(metadata));
        assertFalse(Files.exists(storage.resolve("database")));
        Path report = staged.resolve("verification.json");
        Files.writeString(report, Files.readString(report) + "\n");
        assertThrows(IOException.class, () -> PathSourceStorage.open(storage, 1, 4));
        assertFalse(Files.exists(storage.resolve("database")));
    }

    @Test
    void adoptsExpectedHeadInOrderAndReplaysTheOriginalReceiptOnRestart() throws Exception {
        Path storage = root.resolve("path-source");
        var source = PathSourceStorage.open(storage, 1, 4);
        Revision committed;
        Edit original;
        try {
            var maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService(), source);
            maps.saveDraft(map("village", 2));
            assertNull(maps.get("village"));
            assertTrue(maps.all().isEmpty());
            var first = source.head("village").orElseThrow();
            original = place(first, new UUID(1, 0));
            var next = source.edit("village", original, 1);
            var stale = source.edit("village", place(first, new UUID(2, 0)), 1);
            var applied = assertInstanceOf(Confirmed.class, next.completion().join()).outcome();
            committed = applied.committed().orElseThrow();
            assertEquals(OutcomeKind.HEAD_CONFLICT, assertInstanceOf(Confirmed.class, stale.completion().join()).outcome().kind());
            assertEquals(committed, source.head("village").orElseThrow());
        } finally {
            source.close().join();
        }

        var reopened = PathSourceStorage.open(storage, 1, 4);
        try {
            assertEquals(committed, reopened.head("village").orElseThrow());
            var recovered = reopened.outcome("village", original).completion().join().orElseThrow();
            var replayed = reopened.edit("village", original, 1).completion().join();
            assertEquals(recovered, assertInstanceOf(Confirmed.class, replayed).outcome());
            try (var view = reopened.pin(committed)) {
                assertTrue(view.point(new UUID(1, 0)).isPresent());
                assertTrue(view.point(new UUID(2, 0)).isEmpty());
            }
        } finally {
            reopened.close().join();
        }
    }

    @Test
    void rejectsHandwrittenSelectionInsteadOfFallingBackToTheDefaultDatabase() throws Exception {
        Path storage = root.resolve("path-source");
        Files.createDirectories(storage);
        var selection = new PathSourceStorage.Selection(1, "initial", "a".repeat(64));
        Files.writeString(storage.resolve("selected.json"), StrictJson.GSON.toJson(selection));
        assertThrows(IOException.class, () -> PathSourceStorage.open(storage, 1, 4));
        assertFalse(Files.exists(storage.resolve("database")));
    }

    @Test
    void reopensTheCommittedCatalogueWithoutASeparateLegacyMetadataWrite() throws Exception {
        Path storage = root.resolve("path-source");
        var definition = map("village", 3);
        var source = PathSourceStorage.open(storage, 1, 4);
        try {
            source.ensureSource(definition);
            var repository = source.publications();
            var intent = new PublicationRepository.Intent(new UUID(7, 0), new UUID(7, 1),
                source.head("village").orElseThrow(), new PublicationRepository.Digest("a".repeat(64)),
                Optional.empty(), PublicationRepository.Policy.CURRENT_DRAFT,
                Map.of(PublicationRepository.ArtifactKind.MAP_DEFINITION, MapDefinitionPublication.compatibility(definition)));
            assertEquals(PublicationRepository.State.PENDING, repository.begin(intent).state());
            MapDefinitionPublication.install(repository, intent, definition);
            var receipt = assertInstanceOf(PublicationRepository.Confirmed.class, repository.publish(intent));
            assertEquals(PublicationRepository.State.COMMITTED, receipt.outcome().state());
        } finally {
            source.close().join();
        }

        var reopened = PathSourceStorage.open(storage, 1, 4);
        Path backup = Files.createDirectory(root.resolve("backup"));
        try {
            var legacy = new MapStore(root.resolve("maps"));
            var maps = new MapRepository(legacy, new MapValidationService(), reopened);
            assertTrue(legacy.persistedDefinitions("village").isEmpty());
            assertEquals(definition.revision(), maps.require("village").revision());
            assertEquals(List.of(maps.require("village")), maps.all().stream().toList());

            var repository = assertInstanceOf(H2PublicationRepository.class, reopened.publications());
            var active = reopened.published("village").orElseThrow().operationId();
            var draft = reopened.head("village").orElseThrow();
            var replacement = map("village", 4);
            var pending = new PublicationRepository.Intent(new UUID(7, 2), new UUID(7, 1), draft,
                new PublicationRepository.Digest("a".repeat(64)), Optional.of(active), PublicationRepository.Policy.CURRENT_DRAFT,
                Map.of(PublicationRepository.ArtifactKind.MAP_DEFINITION, MapDefinitionPublication.compatibility(replacement)));
            assertEquals(PublicationRepository.State.PENDING, repository.begin(pending).state());
            MapDefinitionPublication.install(repository, pending, replacement);

            var manifest = repository.manifest(active).orElseThrow().manifest();
            var artifact = manifest.artifacts().get(PublicationRepository.ArtifactKind.MAP_DEFINITION).blob();
            try (var lease = repository.open(artifact)) {
                maps.delete("village");
                assertTrue(maps.all().isEmpty());
                assertTrue(maps.editableMaps().isEmpty());
                assertTrue(maps.hasKnownId("village"));
                assertTrue(lease.read() >= 0);
                assertEquals(0, repository.collect(Optional.empty(), 10).collected());
                var settled = assertInstanceOf(PublicationRepository.Confirmed.class, repository.publish(pending));
                assertEquals(PublicationRepository.State.SOURCE_CONFLICT, settled.outcome().state());
                assertEquals(1, repository.collect(Optional.empty(), 10).collected());
            }
            assertFalse(repository.collect(artifact.digest()));
            repository.backup(backup);
        } finally {
            reopened.close().join();
        }

        Path restoredRoot = root.resolve("restored");
        H2PublicationRepository.restore(backup, Files.createDirectories(restoredRoot.resolve("database")));
        var restored = PathSourceStorage.open(restoredRoot, 1, 4);
        try {
            assertTrue(restored.retired("village"));
            assertTrue(restored.catalogue().isEmpty());
            assertTrue(restored.publications().manifest(new UUID(7, 0)).orElseThrow().unavailableReason().isEmpty());
        } finally {
            restored.close().join();
        }
    }

    @Test
    void largeCheckpointRollsBackPartialRowsThenCommitsOneRevision() throws Exception {
        var storagePath = root.resolve("path-source");
        var actor = UUID.randomUUID();
        var initial = MapDraft.from(map("large_draft", 1)).build(1);
        var edited = MapDraft.from(initial);
        edited.clearExecutionPositions();
        for (int i = 0; i <= 1024; i++) {
            edited.addExecutionPosition(new PositionRegion(i, 64, 0, 0, 0, 1));
        }
        var changed = edited.build(2);
        var expectedDestinations = LegacySourceReader.destinations(changed);
        var operation = UUID.randomUUID();
        var storage = PathSourceStorage.open(storagePath, 2, 4);
        Revision committed;
        try {
            storage.persistDraft(initial, null, UUID.randomUUID(), actor);
            var prior = storage.head(initial.id()).orElseThrow();
            var cancelled = new AtomicBoolean();
            var cancellation = new IoCancellation(cancelled::get, progress -> {
                if (progress.completed() == PreparedDraftCheckpoint.PAGE_ROWS) cancelled.set(true);
            });
            assertThrows(CancellationException.class,
                () -> storage.persistDraft(changed, prior, operation, actor, cancellation, ignored -> {}));
            assertTrue(cancelled.get());
            try (var persisted = storage.openPersistedDraft(initial.id()).orElseThrow()) {
                assertEquals(initial.revision(), persisted.definition().revision());
            }
            assertEquals(prior, storage.head(initial.id()).orElseThrow());
            try (var source = storage.pin(prior)) {
                var newlyAdded = LegacySourceReader.destinationId(initial.id(), "execution/1024",
                    changed.executionPositions().getLast());
                assertTrue(source.destination(newlyAdded).isEmpty());
            }

            storage.persistDraft(changed, prior, operation, actor);
            committed = storage.head(initial.id()).orElseThrow();
            assertEquals(prior.ordinal() + 1, committed.ordinal());
        } finally {
            storage.close().join();
        }

        var reopened = PathSourceStorage.open(storagePath, 2, 4);
        try (var source = reopened.pin(committed)) {
            try (var persisted = reopened.openPersistedDraft(initial.id()).orElseThrow()) {
                assertEquals(changed.executionPositions(), persisted.definition().executionPositions());
            }
            var actual = new java.util.ArrayList<Destination>();
            PathSourceImportVerification.visit(committed, source::destinations, actual::addAll);
            assertEquals(expectedDestinations, actual.stream().sorted(java.util.Comparator.comparing(Destination::id)).toList());
        } finally {
            reopened.close().join();
        }
        try (var staging = Files.list(storagePath.resolve("draft-checkpoints"))) {
            assertEquals(0, staging.count());
        }
    }

    @Test
    void restartRecoversNativeCheckpointAfterLostCommitAcknowledgement() throws Exception {
        var storagePath = root.resolve("path-source");
        var initial = MapDraft.from(map("checkpoint_recovery", 1)).build(1);
        var edited = MapDraft.from(initial);
        edited.setDaySpawn(new PositionRegion(12, 64, 0, 0, 0, 1));
        var checkpoint = edited.build(2);
        var actor = UUID.randomUUID();
        var operation = UUID.randomUUID();
        var storage = PathSourceStorage.open(storagePath, 2, 4);
        Revision prior;
        try {
            storage.persistDraft(initial, null, UUID.randomUUID(), actor);
            prior = storage.head(initial.id()).orElseThrow();
        } finally {
            storage.close().join();
        }

        var transactions = new MapSaveTransactionStore(root.resolve("transactions"));
        var stageOwner = new DraftCheckpointStaging(storagePath.resolve("draft-checkpoints"));
        var staging = stageOwner.begin(initial.id(), prior, operation);
        var markerless = Files.createTempDirectory(storagePath.resolve("draft-checkpoints"), "checkpoint-");
        var unrecognized = Files.createTempDirectory(storagePath.resolve("draft-checkpoints"), "checkpoint-");
        Files.writeString(unrecognized.resolve("unrecognized"), "evidence");
        var unsealed = stageOwner.begin(initial.id(), prior, UUID.randomUUID());
        var orphanOperation = UUID.randomUUID();
        var sealedOrphan = stageOwner.begin(initial.id(), prior, orphanOperation);
        var orphan = new MapSaveTransaction.NativeCheckpoint(prior, orphanOperation, actor, 2, "0".repeat(64),
            sealedOrphan.getFileName().toString());
        stageOwner.seal(sealedOrphan, orphan);
        var foreign = stageOwner.begin("other", prior, UUID.randomUUID());
        var templates = new WorldTemplateStore(root.resolve("templates"));
        var world = Files.createDirectories(root.resolve("world/region"));
        Files.writeString(world.resolve("r.0.0.mca"), "region data");
        templates.publish(initial.id(), 2, world.getParent(), "minecraft:overworld");

        MapSaveTransaction.NativeCheckpoint durableCheckpoint;
        try (var db = H2SourceDatabase.open(storagePath.resolve("database"), 2);
                var source = db.repository().pin(prior);
                var prepared = PreparedDraftCheckpoint.prepare(db, staging, checkpoint, initial, source, operation, actor, new IoCancellation())) {
            durableCheckpoint = prepared.evidence();
            stageOwner.seal(staging, durableCheckpoint);
            var journal = new MapSaveTransaction(initial.id(), initial.worldTemplateId(), 2, checkpoint,
                MapSaveTransaction.SaveKind.DRAFT, MapSaveTransaction.Stage.TEMPLATE_PUBLISHED, false,
                null, null, operation, null, durableCheckpoint);
            transactions.write(journal);
            db.repository().retain(prior, H2PathSourceRepository.RetentionKind.RECOVERY, orphanOperation);
            db.repository().retain(prior, H2PathSourceRepository.RetentionKind.RECOVERY, operation);
            var connection = db.acquire(false);
            try {
                var result = H2Transactions.settle(H2PathSourceRepositoryTest.failAfter(connection, "commit"), prepared::write);
                assertNotNull(result.uncertainty());
                assertNull(result.outcome());
            } finally {
                db.release(false);
            }
        }

        try (var payload = Files.newDirectoryStream(staging,
                path -> !path.getFileName().toString().equals("owner.json"))) {
            for (var entry : payload) Files.delete(entry);
        }
        var leftover = Files.writeString(staging.resolve("unrecognized"), "evidence");
        assertThrows(IOException.class, () -> stageOwner.requireOwner(initial.id(), durableCheckpoint));
        Files.delete(leftover);

        var reopened = PathSourceStorage.open(storagePath, 2, 4);
        try {
            var maps = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService(), reopened);
            var recovery = new MapSaveRecovery(maps, templates, new AcousticArtifactStore(root.resolve("acoustics")), transactions);
            var unreadable = Files.writeString(root.resolve("transactions/unknown.json"), "{");
            assertTrue(recovery.recover().blockedMaps().containsKey("unknown"));
            assertTrue(Files.isDirectory(markerless));
            assertTrue(Files.isDirectory(unsealed));
            assertTrue(Files.isDirectory(sealedOrphan));
            Files.delete(unreadable);

            assertFalse(recovery.recover().blockedMaps().containsKey(initial.id()));
            assertTrue(recovery.evidence(checkpoint).finalized());
            assertEquals(checkpoint, recovery.evidence(checkpoint).receipt().definition());
            assertTrue(templates.exists(initial.id(), 2));
            assertTrue(transactions.loadAll().isEmpty());
            assertEquals(prior.ordinal() + 1, reopened.head(initial.id()).orElseThrow().ordinal());
        } finally {
            reopened.close().join();
        }
        assertFalse(Files.exists(staging));
        assertFalse(Files.exists(markerless));
        assertTrue(Files.isDirectory(unrecognized));
        assertFalse(Files.exists(unsealed));
        assertFalse(Files.exists(sealedOrphan));
        assertTrue(Files.isDirectory(foreign));
        try (var db = H2SourceDatabase.open(storagePath.resolve("database"), 1)) {
            assertFalse(db.repository().release(prior.mapId(), H2PathSourceRepository.RetentionKind.RECOVERY, orphanOperation));
        }
    }

    @Test
    void destinationDraftCheckpointSettlesMetadataAndSourceTogether() throws Exception {
        var actor = UUID.randomUUID();
        var initial = MapDraft.from(map("draft_geometry", 1)).build(1);
        var destination = LegacySourceReader.destinationId(initial.id(), "day-spawn", initial.daySpawn());
        var draft = MapDraft.from(initial);
        draft.setDaySpawn(new PositionRegion(2, 64, 0, 0, 0, 1));
        var moved = draft.build(2);
        var storage = PathSourceStorage.open(root.resolve("path-source"), 2, 4);
        try {
            storage.persistDraft(initial, null, UUID.randomUUID(), actor);
            var base = storage.head(initial.id()).orElseThrow();
            var incompatible = MapDraft.from(initial);
            incompatible.setDaySpawn(null);
            incompatible.setDaySpawn(new PositionRegion(5, 64, 0, 0, 0, 1));
            UUID point = incompatible.daySpawn().objectId();
            var path = new PathCommand(base, UUID.randomUUID(), actor, new CreatePathPoint(point, 0, 64, 0));
            var committed = assertInstanceOf(Confirmed.class, storage.edit(initial.id(), path, 16).completion().join());
            var withPoint = committed.outcome().committed().orElseThrow();

            assertThrows(IOException.class, () -> storage.persistDraft(moved, base, UUID.randomUUID(), actor));
            var staleMetadata = MapDraft.from(initial);
            staleMetadata.setDisplayName("Stale settings");
            assertInstanceOf(HeadConflict.class,
                assertThrows(IOException.class, () -> storage.persistDraft(staleMetadata.build(2), base, UUID.randomUUID(), actor)).getCause());
            var rejected = new AtomicReference<MapSaveTransaction.NativeCheckpoint>();
            assertThrows(IOException.class, () -> storage.persistDraft(incompatible.build(2), withPoint, UUID.randomUUID(), actor,
                new IoCancellation(), rejected::set));
            assertEquals(OutcomeKind.INVALID_EDIT, storage.resolveDraftCheckpoint(initial.id(), rejected.get()).orElseThrow().kind());
            try (var persisted = storage.openPersistedDraft(initial.id()).orElseThrow()) {
                assertEquals(initial.revision(), persisted.definition().revision());
            }
            var operation = UUID.randomUUID();
            storage.persistDraft(moved, withPoint, operation, actor);
            var updated = storage.head(initial.id()).orElseThrow();
            assertEquals(withPoint.ordinal() + 1, updated.ordinal());
            storage.persistDraft(moved, withPoint, operation, actor);
            assertEquals(updated, storage.head(initial.id()).orElseThrow());
            var changedMetadata = MapDraft.from(moved);
            changedMetadata.setDisplayName("Different settings");
            assertInstanceOf(OperationIdConflict.class,
                assertThrows(IOException.class, () -> storage.persistDraft(changedMetadata.build(2), withPoint, operation, actor)).getCause());
            assertInstanceOf(OperationIdConflict.class,
                assertThrows(IOException.class, () -> storage.persistDraft(moved, withPoint, operation, UUID.randomUUID())).getCause());

            draft.setDaySpawn(new PositionRegion(3, 64, 0, 0, 0, 1));
            assertThrows(IOException.class, () -> storage.persistDraft(draft.build(2), updated, UUID.randomUUID(), actor));
            storage.persistDraft(changedMetadata.build(3), updated, UUID.randomUUID(), actor);
            assertEquals(updated, storage.head(initial.id()).orElseThrow());
        } finally {
            storage.close().join();
        }

        var reopened = PathSourceStorage.open(root.resolve("path-source"), 2, 4);
        try {
            try (var persisted = reopened.openPersistedDraft(initial.id()).orElseThrow()) {
                var stored = persisted.definition();
                assertEquals(3L, stored.revision());
                assertEquals(moved.daySpawn(), stored.daySpawn());
            }
            try (var pinned = reopened.pin(reopened.head(initial.id()).orElseThrow())) {
                var target = pinned.destination(destination).orElseThrow();
                assertEquals(2.0, target.target().x());
            }
        } finally {
            reopened.close().join();
        }
    }

    private static Edit place(Revision expected, UUID pointId) {
        var point = new Point(new PathPoint(pointId, 1, 64, 3));
        return new Edit(expected, pointId, new UUID(3, 0), List.of(new Put(point)));
    }
}
