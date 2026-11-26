package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.fixtures.MapFixtures.map;
import static net.methanium.veiled.map.persistence.PathSourceRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDestinationBinding;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.LegacyPathProjection;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StagedPathSourceImportTest {
    @TempDir Path root;

    @Test
    void stagesBothLegacyHeadsAndReplaysCheckedBatchesAfterReopen() throws Exception {
        Path legacy = root.resolve("maps");
        var store = new MapStore(legacy);
        var published = map("village", 3);
        store.save(published);
        var draft = MapDraft.from(published);
        var points = IntStream.range(0, 130).mapToObj(i -> new PathPoint(new UUID(0, i), i, 64, 0)).toList();
        var forward = new PathLink(new UUID(1, 0), points.get(129).id(), points.getFirst().id(), PathLink.Direction.FORWARD);
        var spawnId = new UUID(2, 3);
        var oldSpawn = DestinationKey.of(new PositionRegion(13, 64, 3, 0, 0, 1));
        var binding = new PathDestinationBinding(oldSpawn, List.of(points.getFirst().id()), spawnId);
        draft.setPaths(new PathNetworkDefinition(points, List.of(forward), List.of(binding)));
        store.saveDraft(draft.build(4));
        Path draftFile = legacy.resolve("village/draft.json");
        var document = StrictJson.read(draftFile, 1024 * 1024);
        document.getAsJsonObject("daySpawn").addProperty("objectId", spawnId.toString());
        Files.writeString(draftFile, StrictJson.GSON.toJson(document));
        byte[] original = Files.readAllBytes(draftFile);
        Path staging = root.resolve("staging");

        Path report = StagedPathSourceImport.stage(legacy, staging);
        String verification = Files.readString(report);
        assertEquals(report, StagedPathSourceImport.stage(legacy, staging));
        assertEquals(verification, Files.readString(report));
        assertArrayEquals(original, Files.readAllBytes(draftFile));

        var sources = StrictJson.parse(verification.getBytes(java.nio.charset.StandardCharsets.UTF_8)).getAsJsonArray("sources");
        assertEquals(2, sources.size());
        var captured = LegacySourceReader.capture(draftFile);
        var sourceId = captured.input().sourceMapId();
        try (var owner = H2SourceDatabase.open(staging.resolve("database"), 1)) {
            var repository = owner.repository();
            var head = repository.draftHead(sourceId);
            try (var current = repository.current(head); var pinned = repository.pin(head)) {
                assertEquals(points.get(129), current.point(points.get(129).id()).orElseThrow());
                assertEquals(List.of(forward), current.links(-1, StagedPathSourceImport.PAGE).values());
                assertEquals(List.of(points.getFirst().id()), current.approaches(spawnId, -1, StagedPathSourceImport.PAGE)
                    .values().stream().map(Approach::pointId).toList());
                LegacyPathProjection.requireMatches(pinned, store.loadAll().drafts().getFirst(), () -> {});
                assertThrows(IOException.class, () -> LegacyPathProjection.requireMatches(pinned, published, () -> {}));
            }
        }
    }

    @Test
    void reportsUnmatchedGeometryAmbiguousGeometryAndMissingPointsWithExplicitIntent() throws Exception {
        Path legacy = root.resolve("maps");
        var store = new MapStore(legacy);
        var initial = map("village", 3);
        var draft = MapDraft.from(initial);
        var spawn = new PositionRegion(10, 65, 10, 45, 0, 1);
        draft.setDaySpawn(spawn);
        var point = new PathPoint(new UUID(1, 0), 4, 64, 2);
        var missing = new UUID(1, 1);
        var unknown = DestinationKey.of(new PositionRegion(20, 64, 20, 0, 0, 1));
        var ambiguous = DestinationKey.of(initial.daySpawn());
        var spawnKey = DestinationKey.of(spawn);
        var removed = new UUID(3, 0);
        draft.setPaths(new PathNetworkDefinition(List.of(point), List.of(), List.of(
            new PathDestinationBinding(unknown, List.of(point.id())),
            new PathDestinationBinding(ambiguous, List.of(missing)),
            new PathDestinationBinding(spawnKey, List.of(point.id(), missing)),
            new PathDestinationBinding(spawnKey, List.of(point.id()), removed))));
        store.saveDraft(draft.build(4));

        Path storage = root.resolve("path-source");
        Path staging = Files.createDirectories(storage.resolve("generations")).resolve("initial");
        var report = StrictJson.read(StagedPathSourceImport.stage(legacy, staging), 64 * 1024);
        var source = report.getAsJsonArray("sources").get(0).getAsJsonObject();
        var problems = source.getAsJsonArray("unresolvedBindings").asList().stream()
            .map(value -> value.getAsJsonObject()).toList();
        assertEquals(4, problems.size());
        var removedRow = problems.stream().filter(value -> value.has("sourceObjectId")).findFirst().orElseThrow();
        assertEquals(removed.toString(), removedRow.get("sourceObjectId").getAsString());
        assertEquals("UNKNOWN_DESTINATION", removedRow.get("problem").getAsString());
        var missingRow = problems.stream().filter(value -> value.get("problem").getAsString().equals("MISSING_POINT"))
            .findFirst().orElseThrow();
        assertEquals(spawnKey.digest(), missingRow.getAsJsonObject("legacyKey").get("digest").getAsString());
        assertEquals("EXPLICIT", missingRow.get("configuration").getAsString());
        assertEquals(missing.toString(), missingRow.getAsJsonArray("pointIds").get(0).getAsString());

        var blocked = assertThrows(IOException.class, () -> SourceGenerationActivation.activate(
            legacy, storage, "initial", root.resolve("worlds"), root.resolve("map-transactions")));
        assertTrue(blocked.getMessage().contains("Unresolved legacy bindings"));
        assertFalse(Files.exists(storage.resolve("selected.json")));

        UUID id = UUID.fromString(source.getAsJsonObject("input").get("sourceMapId").getAsString());
        try (var owner = H2SourceDatabase.open(staging.resolve("database"), 1)) {
            var repository = owner.repository();
            try (var view = repository.pin(repository.draftHead(id))) {
                var approach = view.approaches(-1, StagedPathSourceImport.PAGE).values().getFirst();
                assertEquals(point.id(), approach.pointId());
                assertEquals(Configuration.EXPLICIT, view.policy(approach.destinationId()).orElseThrow().configuration());
                assertTrue(view.point(missing).isEmpty());
            }
        }
    }

    @Test
    void mergesMatchingContainedSeatBindingsAndPreservesConflictingIntent() throws Exception {
        Path legacy = root.resolve("maps");
        var store = new MapStore(legacy);
        var point = new PathPoint(new UUID(4, 0), 3, 64, 2);
        var other = new PathPoint(new UUID(4, 1), 7, 64, 2);
        for (var id : List.of("matching", "conflicting")) {
            var draft = MapDraft.from(map(id, 3));
            var seatA = new PositionRegion(2, 64, 1, 0, 0, 1);
            var seatB = new PositionRegion(3, 64, 1, 0, 0, 1);
            draft.setSlotMeetingSeat(0, seatA);
            draft.addPlayerSlot();
            draft.setSlotMeetingSeat(1, seatB);
            var second = id.equals("matching") ? point : other;
            draft.setPaths(new PathNetworkDefinition(List.of(point, other), List.of(), List.of(
                new PathDestinationBinding(DestinationKey.of(seatA), List.of(point.id())),
                new PathDestinationBinding(DestinationKey.of(seatB), List.of(second.id())))));
            store.saveDraft(draft.build(4));
        }

        try (var matching = LegacySourceReader.capture(legacy.resolve("matching/draft.json")).source();
             var conflicting = LegacySourceReader.capture(legacy.resolve("conflicting/draft.json")).source()) {
            var meeting = matching.destinations(-1, StagedPathSourceImport.PAGE).values().stream()
                .filter(value -> value.destinationKind() == DestinationKind.MEETING).findFirst().orElseThrow();
            var approaches = matching.approaches(-1, StagedPathSourceImport.PAGE).values();
            assertEquals(1, approaches.size());
            assertEquals(meeting.id(), approaches.getFirst().destinationId());
            assertEquals(point.id(), approaches.getFirst().pointId());
            assertTrue(matching.unresolvedBindings().isEmpty());
            assertTrue(conflicting.approaches(-1, StagedPathSourceImport.PAGE).values().isEmpty());
            UUID blockedMeeting = conflicting.unresolvedBindings().getFirst().candidates().getFirst();
            assertEquals(Configuration.EXPLICIT, conflicting.policy(blockedMeeting).orElseThrow().configuration());
            assertEquals(List.of(LegacySourceReader.BindingProblem.CONFLICTING_APPROACHES,
                LegacySourceReader.BindingProblem.CONFLICTING_APPROACHES),
                conflicting.unresolvedBindings().stream().map(LegacySourceReader.UnresolvedBinding::problem).toList());
        }
    }

    @Test
    void refusesToContinueAGenerationAfterLegacyInputsChange() throws Exception {
        Path legacy = root.resolve("maps");
        var store = new MapStore(legacy);
        store.save(map("village", 3));
        Path staging = root.resolve("staging");
        var report = StagedPathSourceImport.stage(legacy, staging);
        String originalReport = Files.readString(report);
        store.saveDraft(map("village", 4));

        var failure = assertThrows(IOException.class, () -> StagedPathSourceImport.stage(legacy, staging));
        assertTrue(failure.getMessage().contains("differ from the captured manifest"));
        assertEquals(originalReport, Files.readString(report));
    }

    @Test
    void rejectsAnUnexpectedStagedHeadEvenWhenAllOriginalReceiptsExist() throws Exception {
        Path legacy = root.resolve("maps");
        new MapStore(legacy).save(map("village", 3));
        Path staging = root.resolve("staging");
        StagedPathSourceImport.stage(legacy, staging);
        UUID mapId = LegacySourceReader.capture(legacy.resolve("village/map.json")).input().sourceMapId();
        try (var owner = H2SourceDatabase.open(staging.resolve("database"), 1)) {
            var repository = owner.repository();
            var point = new Point(new PathPoint(new UUID(2, 0), 3, 65, 4));
            var edit = new Edit(repository.draftHead(mapId), new UUID(2, 1), new UUID(2, 2), List.of(new Put(point)));
            var result = assertInstanceOf(Confirmed.class, repository.edit(edit, 1));
            assertEquals(OutcomeKind.APPLIED, result.outcome().kind());
        }

        var failure = assertThrows(IOException.class, () -> StagedPathSourceImport.stage(legacy, staging));
        assertTrue(failure.getMessage().contains("draft head"));
    }
}
