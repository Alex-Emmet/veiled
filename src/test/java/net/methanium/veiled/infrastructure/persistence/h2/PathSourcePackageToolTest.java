package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.packageio.PathSourcePackage;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.validation.PathSourceValidation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PathSourcePackageToolTest {
    private static final UUID MAP = id(1);
    private static final UUID ACTOR = id(2);
    private static final int POINTS = PathNetworkDefinition.MAX_POINTS + 5;
    private static final UUID LIVE = id(20_002);
    private static final UUID DELETED = id(20_001);
    private static final UUID EMPTY = id(20_003);
    private static final Approach APPROACH = new Approach(id(20_004), LIVE, id(100));
    private static final Approach ORPHAN = new Approach(id(20_005), DELETED, id(101));
    private static final PositionRegion TARGET = new PositionRegion(-0.0, 4, 7, -0.0f, 15, 2);
    private static final Destination LOCATION = new Destination(LIVE, DestinationKind.LOCATION, TARGET,
        Optional.of(new LocationPresentation("package_gate", "veiled.map.package_gate")));
    private static final Policy POLICY = new Policy(LIVE, Configuration.EXPLICIT);
    private static final Policy DELETED_POLICY = new Policy(DELETED, Configuration.EXPLICIT);

    @TempDir Path directory;

    @Test
    void roundTripsPublishedHistoricalSourceAboveLegacyCapacityThroughTheOfflineTool() throws Exception {
        Path database = Files.createDirectory(directory.resolve("database"));
        Revision historical;
        UUID operation;
        try (var owner = H2SourceDatabase.create(database, 1)) {
            var repository = owner.repository();
            var head = populate(repository, repository.createMap(MAP));
            head = edit(repository, head, new Put(new Destination(DELETED, DestinationKind.MEETING, TARGET)),
                new Put(LOCATION), new Put(new Destination(EMPTY, DestinationKind.SPAWN, TARGET)),
                new Put(POLICY), new Put(DELETED_POLICY), new Put(APPROACH), new Put(ORPHAN));
            historical = edit(repository, head, new Delete(Kind.POINT, id(100)), new Delete(Kind.DESTINATION, DELETED));

            var publication = H2PublicationRepositoryTest.intent(20_010, historical, null, PublicationRepository.Policy.CURRENT_DRAFT);
            operation = publication.id();
            var publications = owner.publications();
            publications.begin(publication);
            var fixture = Files.writeString(directory.resolve("receipt-fixture"), "compiled");
            for (var kind : publication.required().keySet()) H2PublicationRepositoryTest.install(publications, publication, kind, fixture);
            var committed = H2PublicationRepositoryTest.confirmed(publications.publish(publication));
            assertEquals(PublicationRepository.State.COMMITTED, committed.state());
            edit(repository, historical, new Put(new Point(new PathPoint(id(50_000), 1, 1, 1))));
        }

        Path exported = directory.resolve("navigation-source.ndjson");
        var manifest = run("export", database.toString(), MAP.toString(), "published", exported.toString());
        assertEquals(new PathSourcePackage.Origin(PathSourcePackage.FORMAT, historical, operation), manifest.origin());
        Path destination = directory.resolve("imported");
        assertEquals(manifest, run("import", exported.toString(), destination.toString()));
        assertTrue(Files.readString(destination.resolve("source-package-verification.json")).contains(operation.toString()));

        try (var owner = H2SourceDatabase.open(destination.resolve("database"), 1)) {
            var repository = owner.repository();
            assertEquals(historical, repository.draftHead(MAP));
            try (var restored = repository.pin(historical)) {
                var summary = PathSourceValidation.validate(restored, PathSourcePackage.PAGE, () -> {});
                assertEquals(POINTS - 1, summary.points());
                assertEquals(POINTS * 2 - 5, summary.links());
                assertEquals(2, summary.unresolvedApproaches());
                assertEquals(LOCATION, restored.destination(LIVE).orElseThrow());
                assertEquals(POLICY, restored.policy(LIVE).orElseThrow());
                assertEquals(DELETED_POLICY, restored.policy(DELETED).orElseThrow());
                assertTrue(restored.policy(EMPTY).isEmpty());
                assertTrue(restored.destination(DELETED).isEmpty());
                assertTrue(restored.point(id(100)).isEmpty());
                assertTrue(restored.point(id(50_000)).isEmpty());
                assertEquals(List.of(APPROACH), restored.approaches(LIVE, -1, PathSourcePackage.PAGE).values());
                assertEquals(List.of(ORPHAN), restored.approaches(DELETED, -1, PathSourcePackage.PAGE).values());
                assertTrue(restored.incidentLinks(id(102), -1, PathSourcePackage.PAGE).values().stream()
                    .anyMatch(link -> link.direction() == PathLink.Direction.BOTH));
            }
            Path repeated = directory.resolve("repeated.ndjson");
            assertEquals(manifest, PathSourcePackage.export(repeated, repository, manifest.origin(), new IoCancellation()));
            assertEquals(-1, Files.mismatch(exported, repeated));
            var revised = edit(repository, historical, new Put(new Point(new PathPoint(id(100), 0, 4, 7))));
            try (var restored = repository.current(revised)) {
                assertTrue(restored.point(id(100)).isPresent());
                assertEquals(List.of(APPROACH), restored.approaches(LIVE, -1, PathSourcePackage.PAGE).values());
            }
        }
    }

    @Test
    void rejectsTamperedManifestWithoutLeavingAnImportGeneration() throws Exception {
        Path database = Files.createDirectory(directory.resolve("database"));
        try (var owner = H2SourceDatabase.create(database, 1)) {
            var repository = owner.repository();
            edit(repository, repository.createMap(MAP), new Put(new Point(new PathPoint(id(100), 3, 4, 5))));
        }
        Path exported = directory.resolve("navigation-source.ndjson");
        run("export", database.toString(), MAP.toString(), "1", exported.toString());
        var canonical = Files.readString(exported, StandardCharsets.UTF_8);
        var changed = canonical.replace("\"x\":3.0", "\"x\":4.0");
        assertNotEquals(canonical, changed);
        Files.writeString(exported, changed);
        Path destination = directory.resolve("imported");

        assertThrows(IOException.class, () -> run("import", exported.toString(), destination.toString()));
        assertFalse(Files.exists(destination));
        try (var files = Files.list(directory)) {
            assertFalse(files.anyMatch(path -> path.getFileName().toString().startsWith(".source-package-import-")));
        }
    }

    @Test
    void rebuildsCrossingCoverageWhenImportingAPinnedSourcePackage() throws Exception {
        Path database = Files.createDirectory(directory.resolve("database"));
        var from = new PathPoint(id(1), -200, 4, 4);
        var to = new PathPoint(id(2), 200, 4, 4);
        var link = new PathLink(id(3), from.id(), to.id(), PathLink.Direction.BOTH);
        Revision revision;
        try (var owner = H2SourceDatabase.create(database, 1)) {
            var repository = owner.repository();
            revision = edit(repository, repository.createMap(MAP), new Put(new Point(from)), new Put(new Point(to)), new Put(new Link(link)));
        }
        var exported = directory.resolve("crossing.ndjson");
        var target = directory.resolve("imported");
        run("export", database.toString(), MAP.toString(), Long.toString(revision.ordinal()), exported.toString());
        run("import", exported.toString(), target.toString());

        var allowance = new Allowance(10, 32_768, 200);
        try (var owner = H2SourceDatabase.open(target.resolve("database"), 1);
             var current = owner.repository().current(revision);
             var pinned = owner.repository().pin(revision)) {
            var expected = List.of(new PositionedLink(link, from, to));
            var cell = new Cell(0, 0, 0);
            assertEquals(expected, current.links(cell, -1, allowance).values());
            assertEquals(expected, pinned.links(cell, -1, allowance).values());
        }
    }

    private static Revision populate(PathSourceRepository repository, Revision head) {
        var rows = new ArrayList<Change>();
        for (int i = 0; i < POINTS; i++) {
            rows.add(new Put(new Point(new PathPoint(id(100 + i), i, 4, 7))));
            if (rows.size() == 128) {
                head = edit(repository, head, rows.toArray(Change[]::new));
                rows.clear();
            }
        }
        head = edit(repository, head, rows.toArray(Change[]::new));
        rows.clear();
        for (int i = 0; i < POINTS; i++) {
            for (int step = 1; step <= 2 && i + step < POINTS; step++) {
                var direction = step == 1 ? PathLink.Direction.FORWARD : PathLink.Direction.BOTH;
                rows.add(new Put(new Link(new PathLink(id(10_000 + i * 2 + step), id(100 + i), id(100 + i + step), direction))));
                if (rows.size() == 128) {
                    head = edit(repository, head, rows.toArray(Change[]::new));
                    rows.clear();
                }
            }
        }
        return edit(repository, head, rows.toArray(Change[]::new));
    }

    private static Revision edit(PathSourceRepository repository, Revision head, Change... changes) {
        var command = new Edit(head, UUID.randomUUID(), ACTOR, List.of(changes));
        var result = assertInstanceOf(Confirmed.class, repository.edit(command, 128)).outcome();
        assertEquals(OutcomeKind.APPLIED, result.kind());
        return result.committed().orElseThrow();
    }

    private static PathSourcePackage.Manifest run(String... args) throws Exception {
        return PathSourcePackageTool.run(args, new IoCancellation());
    }

    private static UUID id(int value) { return new UUID(0, value); }
}
