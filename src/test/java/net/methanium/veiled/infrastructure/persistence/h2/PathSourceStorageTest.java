package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.fixtures.MapFixtures.largeCartography;
import static net.methanium.veiled.map.fixtures.MapFixtures.map;
import static net.methanium.veiled.map.persistence.PathSourceRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorAction.CreatePathPoint;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticValidationReceipt;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.TemplateManifest;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.MapRepository;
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
        assertThrows(IOException.class, () -> PathSourceStorage.open(storage, 1, 4));
        Files.delete(storage.resolve("activation.json"));
        assertThrows(IOException.class, () -> PathSourceStorage.open(storage, 1, 4));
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
            assertEquals(List.of(definition, draftDefinition), maps.persistedDefinitions("village"));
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
    void destinationDraftCheckpointSettlesMetadataAndSourceTogether() throws Exception {
        var actor = UUID.randomUUID();
        var initial = MapDraft.from(map("draft_geometry", 1)).build(1);
        var destination = LegacySourceReader.destinationId(initial.id(), "day-spawn", initial.daySpawn());
        var draft = MapDraft.from(initial);
        draft.setDaySpawn(new PositionRegion(2, 64, 0, 0, 0, 1));
        var moved = draft.build(2);
        var storage = PathSourceStorage.open(root.resolve("path-source"), 2, 4);
        try {
            storage.persistDraft(initial, null, null, UUID.randomUUID(), actor);
            var base = storage.head(initial.id()).orElseThrow();
            UUID point = UUID.randomUUID();
            var path = new PathCommand(base, UUID.randomUUID(), actor, new CreatePathPoint(point, 0, 64, 0));
            var committed = assertInstanceOf(Confirmed.class, storage.edit(initial.id(), path, 16).completion().join());
            var withPoint = committed.outcome().committed().orElseThrow();

            assertThrows(IOException.class, () -> storage.persistDraft(moved, initial, base, UUID.randomUUID(), actor));
            assertEquals(initial.revision(), storage.persistedDraft(initial.id()).orElseThrow().revision());
            var operation = UUID.randomUUID();
            storage.persistDraft(moved, initial, withPoint, operation, actor);
            var updated = storage.head(initial.id()).orElseThrow();
            assertEquals(withPoint.ordinal() + 1, updated.ordinal());
            storage.persistDraft(moved, initial, withPoint, operation, actor);
            assertEquals(updated, storage.head(initial.id()).orElseThrow());

            draft.setDaySpawn(new PositionRegion(3, 64, 0, 0, 0, 1));
            assertThrows(IOException.class, () -> storage.persistDraft(draft.build(2), moved, updated, UUID.randomUUID(), actor));
            assertEquals(updated, storage.head(initial.id()).orElseThrow());
        } finally {
            storage.close().join();
        }

        var reopened = PathSourceStorage.open(root.resolve("path-source"), 2, 4);
        try {
            var stored = reopened.persistedDraft(initial.id()).orElseThrow();
            assertEquals(moved.daySpawn(), stored.daySpawn());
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
