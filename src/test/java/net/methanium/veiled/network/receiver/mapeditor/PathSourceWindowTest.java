package net.methanium.veiled.network.receiver.mapeditor;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.network.codec.cartography.PathSourceRows;
import net.methanium.veiled.network.payload.cartography.AuthoredPathWindowProtocol;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Kind;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Request;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Status;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PathSourceWindowTest {
    private static final UUID SESSION = id(-1);
    private static final UUID MAP = id(-2);
    private static final UUID ACTOR = id(-3);

    @TempDir Path directory;

    @Test
    void encodesVisibleSectionsAndPagesOnlyTheRequestedCorridorControls() throws Exception {
        try (var database = H2SourceDatabase.create(directory, 1)) {
            var repository = database.repository();
            var initial = repository.createAuthoredMap(MAP, id(100), ACTOR);
            var road = new PathLink(id(10), id(1), id(2), PathLink.Direction.BOTH);
            var corridor = new Corridor(id(11), new Owner(OwnerKind.LINK, road.id()), new Envelope(1, 0, 3),
                java.util.Set.of(Traversal.WALK));
            var changes = new ArrayList<Change>(List.of(new Put(new Point(new PathPoint(id(1), 0, 64, 0))),
                new Put(new Point(new PathPoint(id(2), 64, 64, 0))), new Put(new Link(road)), new Put(corridor)));
            for (int i = 0; i < 13; i++) {
                changes.add(new Put(new Control(id(20 + i), corridor.id(), i, new Position(i + 8, 64, 68), ControlRole.WAYPOINT)));
            }
            var head = apply(repository, initial, changes);
            try (var view = repository.pin(head)) {
                var cell = Cell.containing(10, 64, 68);
                var sectionRequest = new AuthoredPathWindowProtocol.Request(SESSION, head.ordinal(),
                    AuthoredPathWindowProtocol.Query.SECTIONS, cell, null, -1);
                var sections = PathSourceWindow.read(view, sectionRequest);
                assertEquals(AuthoredPathWindowProtocol.ROWS, sections.rows().size());
                assertFalse(sections.exhausted());
                var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
                try {
                    AuthoredPathWindowProtocol.Page.CODEC.encode(buffer, sections);
                    assertEquals(sections, AuthoredPathWindowProtocol.Page.CODEC.decode(buffer));
                    assertFalse(buffer.isReadable());
                } finally {
                    buffer.release();
                }

                var controls = PathSourceWindow.read(view, new AuthoredPathWindowProtocol.Request(SESSION, head.ordinal(),
                    AuthoredPathWindowProtocol.Query.CONTROLS, null, corridor.id(), -1));
                assertEquals(12, controls.rows().size());
                var rest = PathSourceWindow.read(view, new AuthoredPathWindowProtocol.Request(SESSION, head.ordinal(),
                    AuthoredPathWindowProtocol.Query.CONTROLS, null, corridor.id(), controls.through()));
                assertEquals(1, rest.rows().size());
                assertTrue(rest.exhausted());
                var stale = PathSourceWindow.read(view, new AuthoredPathWindowProtocol.Request(SESSION, initial.ordinal(),
                    AuthoredPathWindowProtocol.Query.CONTROLS, null, corridor.id(), controls.through()));
                assertEquals(Status.STALE, stale.status());
            }
        }
    }

    @Test
    void readsCellContinuationsAndKeepsRelatedEndpointsAcrossCells() throws Exception {
        try (var database = H2SourceDatabase.create(directory, 1)) {
            var repository = database.repository();
            var changes = new ArrayList<Change>();
            for (int i = 0; i < 49; i++) changes.add(new Put(new Point(new PathPoint(id(i), i * 0.5, 0, 0))));

            var outside = new PathPoint(id(49), 64, 0, 0);
            var road = new PathLink(id(50), id(0), outside.id(), PathLink.Direction.FORWARD);
            changes.add(new Put(new Point(outside)));
            changes.add(new Put(new Link(road)));
            var head = apply(repository, repository.createMap(MAP), changes);

            try (var pinned = repository.pin(head)) {
                var cell = new Cell(0, 0, 0);
                var first = PathSourceWindow.read(pinned, new Request(SESSION, head.ordinal(), Kind.CELL, cell, null, -1));
                assertEquals(48, PathSourceRows.decode(first.bytes()).size());
                assertFalse(first.exhausted());
                var last = PathSourceWindow.read(pinned, new Request(SESSION, head.ordinal(), Kind.CELL, cell, null, first.through()));
                assertEquals(1, PathSourceRows.decode(last.bytes()).size());
                assertTrue(last.exhausted());

                var incident = PathSourceWindow.read(pinned, new Request(SESSION, head.ordinal(), Kind.INCIDENT, null, id(0), -1));
                var rows = PathSourceRows.decode(incident.bytes()).stream().map(PathSourceRows.Change::row).toList();
                assertEquals(List.of(new PathSourceRows.Link(road), new PathSourceRows.Point(pinned.point(id(0)).orElseThrow()),
                    new PathSourceRows.Point(outside)), rows);

                var stale = PathSourceWindow.read(pinned, new Request(SESSION, head.ordinal() - 1, Kind.CELL, cell, null, -1));
                assertEquals(Status.STALE, stale.status());
            }
        }
    }

    @Test
    void pagesLongCrossingsWithBothEndpointsOutsideTheWindow() throws Exception {
        try (var database = H2SourceDatabase.create(directory, 1)) {
            var repository = database.repository();
            var changes = new ArrayList<Change>();
            var expected = new LinkedHashSet<PathLink>();
            var cell = new Cell(-1, 0, 0);
            var from = new PathPoint(id(1), -50_000, 4, 4);
            changes.add(new Put(new Point(from)));
            for (int i = 0; i < 28; i++) {
                var to = new PathPoint(id(2 + i), 50_000, 4, 4 + i / 4.0);
                var link = new PathLink(id(50 + i), from.id(), to.id(), PathLink.Direction.FORWARD);
                changes.add(new Put(new Point(to)));
                changes.add(new Put(new Link(link)));
                expected.add(link);
            }
            var candidateOutside = new PathPoint(id(100), 50_000, 500, 4);
            changes.add(new Put(new Point(candidateOutside)));
            changes.add(new Put(new Link(new PathLink(id(101), from.id(), candidateOutside.id(), PathLink.Direction.FORWARD))));
            var head = apply(repository, repository.createMap(MAP), changes);

            try (var current = repository.current(head)) {
                assertTrue(PathSourceRows.decode(PathSourceWindow.read(current,
                    new Request(SESSION, head.ordinal(), Kind.CELL, cell, null, -1)).bytes()).isEmpty());
                var seen = new LinkedHashSet<PathLink>();
                long through = -1;
                int pages = 0;
                boolean exhausted;
                do {
                    var reply = PathSourceWindow.read(current, new Request(SESSION, head.ordinal(), Kind.CELL_LINKS, cell, null, through));
                    assertEquals(Status.READY, reply.status());
                    assertTrue(reply.through() > through);
                    through = reply.through();
                    exhausted = reply.exhausted();
                    pages++;
                    var rows = PathSourceRows.decode(reply.bytes());
                    assertTrue(rows.size() <= PathSourceWindowProtocol.LINKS_PER_QUERY * 3);
                    for (var change : rows) {
                        if (change.row() instanceof PathSourceRows.Link(var link)) assertTrue(seen.add(link));
                        else if (change.row() instanceof PathSourceRows.Point(var point)) assertTrue(Math.abs(point.x()) >= 50_000);
                        else fail("Unexpected source row " + change.row());
                    }
                } while (!exhausted && pages < 5);
                assertTrue(exhausted);
                assertEquals(3, pages);
                assertEquals(List.copyOf(expected), List.copyOf(seen));
            }
        }
    }

    @Test
    void keepsPinnedEndpointsAcrossScaleChangesMovesAndDeletion() throws Exception {
        try (var database = H2SourceDatabase.create(directory, 1)) {
            var repository = database.repository();
            var cell = new Cell(0, 0, 0);
            var distant = new Cell(2_000, 0, 0);
            var from = new PathPoint(id(1), -40, 6, 6);
            var to = new PathPoint(id(2), 40, 6, 6);
            var road = new PathLink(id(3), from.id(), to.id(), PathLink.Direction.BOTH);
            var head = apply(repository, repository.createMap(MAP), List.of(new Put(new Point(from)), new Put(new Point(to)), new Put(new Link(road))));
            var allowance = new Allowance(10, 32_768, 200);
            try (var pinned = repository.pin(head); var stale = repository.current(head)) {
                var extended = new PathPoint(to.id(), 100_000, 6, 6);
                var longer = apply(repository, head, List.of(new Put(new Point(extended)), new Put(new Link(road))));
                assertThrows(HeadConflict.class, () -> stale.links(cell, -1, allowance));
                try (var current = repository.current(longer)) {
                    assertEquals(List.of(new PositionedLink(road, from, extended)), current.links(cell, -1, allowance).values());
                    assertEquals(List.of(new PositionedLink(road, from, extended)), current.links(distant, -1, allowance).values());
                }
                try (var atLonger = repository.pin(longer)) {
                    var raised = new PathPoint(from.id(), -40, 1_000, 6);
                    var moved = apply(repository, longer, List.of(new Put(new Point(raised))));
                    try (var current = repository.current(moved)) {
                        assertTrue(current.links(cell, -1, allowance).values().isEmpty());
                    }
                    var deleted = apply(repository, moved, List.of(new Delete(PathSourceRepository.Kind.POINT, from.id())));
                    try (var current = repository.current(deleted)) {
                        var page = current.links(cell, -1, allowance);
                        assertTrue(page.values().isEmpty());
                        assertEquals(-1, page.scannedThrough());
                    }
                    try (var afterDelete = repository.pin(deleted)) {
                        assertTrue(afterDelete.links(cell, -1, allowance).values().isEmpty());
                        assertTrue(afterDelete.incidentLinks(to.id(), -1, allowance).values().isEmpty());
                    }
                    assertEquals(List.of(new PositionedLink(road, from, extended)), atLonger.links(cell, -1, allowance).values());
                }
                assertEquals(List.of(new PositionedLink(road, from, to)), pinned.links(cell, -1, allowance).values());
                assertTrue(pinned.links(distant, -1, allowance).values().isEmpty());
                var limited = pinned.links(cell, -1, new Allowance(10, 32_768, 21));
                assertEquals(List.of(new PositionedLink(road, from, to)), limited.values());
                assertFalse(limited.exhausted());
                assertTrue(pinned.links(cell, limited.scannedThrough(), allowance).exhausted());
                assertThrows(IllegalArgumentException.class, () -> pinned.links(cell, -1, new Allowance(1, 1, 200)));
                assertThrows(IllegalArgumentException.class, () -> pinned.links(cell, -1, new Allowance(1, 32_768, 1)));
            }
        }
    }

    @Test
    void advancesPastAnEmptyPageOfConservativeCandidates() throws Exception {
        try (var database = H2SourceDatabase.create(directory, 1)) {
            var repository = database.repository();
            var from = new PathPoint(id(1), -50_000, 4, 4);
            var to = new PathPoint(id(2), 50_000, 4, 4);
            var link = new PathLink(id(100), from.id(), to.id(), PathLink.Direction.FORWARD);
            var changes = new ArrayList<Change>(List.of(new Put(new Point(from)), new Put(new Point(to)), new Put(new Link(link))));
            for (int i = 0; i < PathSourceWindowProtocol.LINKS_PER_QUERY; i++) {
                var outside = new PathPoint(id(10 + i), 50_000, 500 + i, 4);
                changes.add(new Put(new Point(outside)));
                changes.add(new Put(new Link(new PathLink(id(50 + i), from.id(), outside.id(), PathLink.Direction.FORWARD))));
            }
            var head = apply(repository, repository.createMap(MAP), changes);
            try (var current = repository.current(head)) {
                var cell = new Cell(0, 0, 0);
                var first = PathSourceWindow.read(current, new Request(SESSION, head.ordinal(), Kind.CELL_LINKS, cell, null, -1));
                assertTrue(PathSourceRows.decode(first.bytes()).isEmpty());
                assertFalse(first.exhausted());
                assertTrue(first.through() >= 0);
                var last = PathSourceWindow.read(current,
                    new Request(SESSION, head.ordinal(), Kind.CELL_LINKS, cell, null, first.through()));
                assertTrue(last.exhausted());
                assertEquals(List.of(new PathSourceRows.Link(link), new PathSourceRows.Point(from), new PathSourceRows.Point(to)),
                    PathSourceRows.decode(last.bytes()).stream().map(PathSourceRows.Change::row).toList());
            }
        }
    }

    @Test
    void retainsExplicitPolicyWhenThereAreNoApproaches() throws Exception {
        try (var database = H2SourceDatabase.create(directory, 1)) {
            var repository = database.repository();
            var target = new PositionRegion(new PositionTarget(new PositionAnchor(1, 2, 3, 0, 0), 2, 1));
            var destination = new Destination(id(0), DestinationKind.SPAWN, target);
            var head = apply(repository, repository.createMap(MAP),
                List.of(new Put(destination), new Put(new Policy(destination.id(), Configuration.EXPLICIT))));

            try (var pinned = repository.pin(head)) {
                for (var kind : List.of(Kind.APPROACHES, Kind.POLICY)) {
                    var page = PathSourceWindow.read(pinned, new Request(SESSION, head.ordinal(), kind, null, destination.id(), -1));
                    assertEquals(List.of(new PathSourceRows.Change(new PathSourceRows.Policy(DestinationKey.of(target), destination.id()), false)),
                        PathSourceRows.decode(page.bytes()));
                    assertTrue(page.exhausted());
                }
            }
        }
    }

    @Test
    void summarizesAnExplicitPolicyWithValidAndDeletedApprovals() throws Exception {
        try (var database = H2SourceDatabase.create(directory, 1)) {
            var repository = database.repository();
            var target = new PositionRegion(new PositionTarget(new PositionAnchor(1, 2, 3, 0, 0), 2, 1));
            var object = new Destination(id(0), DestinationKind.SPAWN, target);
            var present = new Point(new PathPoint(id(1), 1, 2, 3));
            var deleted = new Point(new PathPoint(id(2), 2, 2, 3));
            var configured = apply(repository, repository.createMap(MAP), List.of(new Put(object),
                new Put(present), new Put(deleted), new Put(new Policy(object.id(), Configuration.EXPLICIT)),
                new Put(new Approach(id(3), object.id(), present.id())),
                new Put(new Approach(id(4), object.id(), deleted.id()))));
            var broken = apply(repository, configured, List.of(new Delete(PathSourceRepository.Kind.POINT, deleted.id())));

            try (var pinned = repository.pin(configured)) {
                var ready = PathSourceWindow.read(pinned, new Request(SESSION, configured.ordinal(), Kind.POLICY, null, object.id(), -1));
                assertEquals(3, PathSourceRows.decode(ready.bytes()).size());
            }
            try (var pinned = repository.pin(broken)) {
                var ready = PathSourceWindow.read(pinned, new Request(SESSION, broken.ordinal(), Kind.POLICY, null, object.id(), -1));
                var rows = PathSourceRows.decode(ready.bytes()).stream().map(PathSourceRows.Change::row).toList();
                assertEquals(List.of(new PathSourceRows.Policy(DestinationKey.of(target), object.id()),
                    new PathSourceRows.Approval(object.id().toString(), deleted.id())), rows);
            }
        }
    }

    private static Revision apply(PathSourceRepository repository, Revision head, List<Change> changes) {
        var confirmed = assertInstanceOf(Confirmed.class, repository.edit(new Edit(head, UUID.randomUUID(), ACTOR, changes), 64));
        return confirmed.outcome().committed().orElseThrow();
    }

    private static UUID id(int value) {
        return new UUID(0, value);
    }
}
