package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.navigation.PathPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CanonicalSourceForkTest {
    @TempDir Path root;

    @Test void copiesHistoricalRowsInDurableBatchesAndReplaysTheSameOperation() throws Exception {
        Path directory = Files.createDirectory(root.resolve("source"));
        UUID map = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        UUID operation = UUID.randomUUID();
        Revision selected;
        var position = new net.methanium.veiled.map.model.position.PositionRegion(
            new net.methanium.veiled.map.model.position.PositionTarget(
                new net.methanium.veiled.map.model.position.PositionAnchor(0, 0, 0, 0, 0), 1, 1));
        var destination = new Destination(UUID.randomUUID(), DestinationKind.SPAWN, position);
        UUID approach = UUID.randomUUID();
        List<PathPoint> points = new ArrayList<>();
        try (var database = H2SourceDatabase.create(directory, 1)) {
            var repository = database.repository();
            var head = repository.createMap(map);
            for (int page = 0; page < 3; page++) {
                var changes = new ArrayList<Change>();
                for (int row = 0; row < 200; row++) {
                    var point = new PathPoint(UUID.randomUUID(), row, page, 0);
                    points.add(point);
                    changes.add(new Put(new Point(point)));
                }
                var outcome = (Confirmed) repository.edit(new Edit(head, UUID.randomUUID(), actor, changes), 256);
                head = outcome.outcome().committed().orElseThrow();
            }
            var link = new net.methanium.veiled.map.navigation.PathLink(UUID.randomUUID(), points.getFirst().id(),
                points.getLast().id(), net.methanium.veiled.map.navigation.PathLink.Direction.FORWARD);
            head = ((Confirmed) repository.edit(new Edit(head, UUID.randomUUID(), actor, List.of(
                new Put(destination), new Put(new Policy(destination.id(), Configuration.EXPLICIT)),
                new Put(new Link(link)), new Put(new Approach(approach, destination.id(), points.getFirst().id())))), 256))
                .outcome().committed().orElseThrow();
            selected = head;
            repository.edit(new Edit(head, UUID.randomUUID(), actor,
                List.of(new Delete(Kind.POINT, points.getFirst().id()))), 256);
            try (var source = repository.pin(selected)) {
                var metadata = net.methanium.veiled.map.authoring.MapDraft.lobby("source", "source", "source",
                    new net.methanium.veiled.map.model.geometry.CircularPlayArea(0, 0, 64), position).build(1);
                var fork = net.methanium.veiled.map.persistence.CanonicalForkMetadata.create("target", metadata, source, new IoCancellation());
                assertEquals(destination.id(), fork.daySpawn().objectId());
                assertTrue(fork.paths().points().isEmpty());
                var copied = CanonicalSourceFork.copy(database, source, operation, actor, new IoCancellation());
                assertEquals(copied, CanonicalSourceFork.copy(database, source, operation, actor, new IoCancellation()));
                try (var target = repository.pin(copied)) {
                    assertEquals(points.getFirst(), target.point(points.getFirst().id()).orElseThrow());
                    assertEquals(points.getLast(), target.point(points.getLast().id()).orElseThrow());
                    assertEquals(destination, target.destination(destination.id()).orElseThrow());
                    assertEquals(Configuration.EXPLICIT, target.policy(destination.id()).orElseThrow().configuration());
                    assertEquals(approach, target.approaches(-1, CanonicalSourceFork.PAGE).values().getFirst().id());
                    assertEquals(link, target.links(-1, CanonicalSourceFork.PAGE).values().getFirst());
                }
            }
        }
        try (var database = H2SourceDatabase.open(directory, 1); var source = database.repository().pin(selected)) {
            var copied = CanonicalSourceFork.copy(database, source, operation, actor, new IoCancellation());
            assertEquals(3, copied.ordinal());
            try (var target = database.repository().pin(copied)) {
                assertEquals(points.getFirst(), target.point(points.getFirst().id()).orElseThrow());
            }
        }
    }
}
