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
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;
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
    void roundTripsAuthoredGeometryEntriesAndRequiredCoverage() throws Exception {
        Path database = Files.createDirectory(directory.resolve("authored"));
        var first = id(100);
        var second = id(101);
        var road = new PathLink(id(102), first, second, PathLink.Direction.BOTH, PathLink.Preference.STRONG);
        var corridor = new Corridor(id(103), new Owner(OwnerKind.LINK, road.id()), new Envelope(2, 1, 3),
            java.util.Set.of(Traversal.CLIMB, Traversal.WALK));
        var control = new Control(id(104), corridor.id(), 300, new Position(8, 64, 70), ControlRole.WAYPOINT);
        var region = new EntryRegion(id(105), new Position(0, 60, 0), new Position(9, 68, 11));
        var binding = new EntryBinding(id(106), region.id(), corridor.id(), Direction.REVERSE,
            new ShapeLocation(first, control.id(), 0.7), new ShapeLocation(first, control.id(), 0.1));
        var domain = new OriginDomain(id(107));
        var member = new OriginMember(id(108), domain.id(), OriginKind.ENTRY_REGION, region.id());
        var required = new RequiredRoute(id(109), domain.id(), LOCATION.id(), "0".repeat(64));
        Revision revision;
        try (var owner = H2SourceDatabase.create(database, 1)) {
            var repository = owner.repository();
            var head = repository.createAuthoredMap(MAP, id(17), ACTOR);
            revision = edit(repository, head, new Put(new Point(new PathPoint(first, 0, 64, 0))),
                new Put(new Point(new PathPoint(second, 16, 64, 0))), new Put(new Link(road)), new Put(LOCATION),
                new Put(corridor), new Put(control), new Put(region), new Put(binding), new Put(domain), new Put(member), new Put(required));
            Path invalid = directory.resolve("legacy.ndjson");
            assertThrows(IOException.class, () -> PathSourcePackage.export(invalid, repository,
                new PathSourcePackage.Origin(PathSourcePackage.FORMAT, revision, null), new IoCancellation()));
        }

        Path exported = directory.resolve("authored.ndjson");
        var manifest = run("export", database.toString(), MAP.toString(), Long.toString(revision.ordinal()), exported.toString());
        assertEquals(PathSourcePackage.AUTHORED_FORMAT, manifest.origin().format());
        try (var source = PathSourcePackageImport.openTemporary(exported, new IoCancellation()); var view = source.pin()) {
            assertEquals(manifest, source.manifest());
            assertTrue(view.routingSettings().isPresent());
            assertEquals(List.of(road), view.links(-1, PathSourcePackage.PAGE).values());
            assertEquals(member, view.authored(Kind.ORIGIN_MEMBER, member.id()).orElseThrow());
            assertEquals(required, view.authored(Kind.REQUIRED_ROUTE, required.id()).orElseThrow());
            assertEquals(binding, view.authored(Kind.ENTRY_BINDING, binding.id()).orElseThrow());
            var allowance = new Allowance(4, 8_192, 64);
            assertEquals(2, view.sections(Cell.containing(8, 64, 70), -1, allowance).values().size());
            assertEquals(List.of(region), view.entries(Cell.containing(8, 64, 1), -1, allowance).values());
        }
    }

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
        editNewMap(database, new Put(new Point(new PathPoint(id(100), 3, 4, 5))));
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
        var revision = editNewMap(database, new Put(new Point(from)), new Put(new Point(to)), new Put(new Link(link)));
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

    private static Revision editNewMap(Path database, Change... changes) throws Exception {
        try (var owner = H2SourceDatabase.create(database, 1)) {
            var repository = owner.repository();
            return edit(repository, repository.createMap(MAP), changes);
        }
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
