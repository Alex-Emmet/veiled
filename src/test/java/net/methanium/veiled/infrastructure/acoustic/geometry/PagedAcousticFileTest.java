package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldRequest;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldResult;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldScheduler;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticPagesPending;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticPathfinder;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticValidationReceipt;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PagedAcousticFileTest {
    @TempDir Path directory;

    @Test
    void connectsAcrossSectionsWithADoorPairAndHandlesSparseBounds() throws IOException {
        var store = new AcousticArtifactStore(directory.resolve("acoustics"));
        var lower = door(15, DoubleBlockHalf.LOWER);
        var upper = door(16, DoubleBlockHalf.UPPER);
        var first = page(new AcousticPageKey(0, 0, 0), AcousticPageKey.localCell(lower.position()), 3840, lower);
        var second = page(new AcousticPageKey(0, 1, 0), AcousticPageKey.localCell(upper.position()), 3840, upper);
        var binding = binding();

        var stage = store.stagePaged(binding, descriptor(), List.of(first, second).iterator(), new IoCancellation());
        try (var source = PagedAcousticFile.open(stage, "map", 7, () -> {})) {
            assertEquals(descriptor(), source.descriptor());
            assertEquals(List.of(lower, upper), source.readChunkPortals(0, 0));
            assertTrue(source.readChunkPortals(1, 0).isEmpty());
            assertEquals(upper, source.readPage(second.key()).orElseThrow().portalAt(0));
            assertEquals(3840, source.readPage(second.key()).orElseThrow().roomAt(0));
            assertTrue(source.readPage(new AcousticPageKey(20, 0, 0)).isEmpty());
        }
        assertFalse(store.exists("map", 7));
        store.discardStaging(binding);
        assertFalse(Files.exists(stage));
    }

    @Test
    void rejectsSplitAndMergedRoomsAndRemovesFailedStaging() throws IOException {
        var store = new AcousticArtifactStore(directory.resolve("acoustics"));
        var binding = binding();
        var west = new AcousticPageKey(0, 0, 0);
        var east = new AcousticPageKey(1, 0, 0);
        var left = page(west, 15, 15, null);

        var split = List.of(left, page(east, 0, 4096, null));
        assertThrows(InvalidAcousticArtifactException.class,
            () -> store.stagePaged(binding, descriptor(), split.iterator(), new IoCancellation()));

        var merged = List.of(left, page(east, 1, 15, null));
        assertThrows(InvalidAcousticArtifactException.class,
            () -> store.stagePaged(binding, descriptor(), merged.iterator(), new IoCancellation()));

        var connected = List.of(left, page(east, 0, 15, null));
        assertTrue(Files.exists(store.stagePaged(binding, descriptor(), connected.iterator(), new IoCancellation())));
    }

    @Test
    void rejectsUnpairedDoorsAtSectionBoundaries() {
        var store = new AcousticArtifactStore(directory.resolve("acoustics"));
        var lower = door(15, DoubleBlockHalf.LOWER);
        var first = page(new AcousticPageKey(0, 0, 0), AcousticPageKey.localCell(lower.position()), 3840, lower);
        var second = page(new AcousticPageKey(1, 0, 0), 0, 4096, null);
        assertThrows(InvalidAcousticArtifactException.class,
            () -> store.stagePaged(binding(), descriptor(), List.of(first, second).iterator(), new IoCancellation()));
    }

    @Test
    void wrapperCopiesShareCloseBeforeDeleteProgress() throws IOException {
        var file = directory.resolve("topology");
        PagedAcousticFile.write(file, descriptor(), connectedPages().iterator(), () -> {});
        var staging = Files.createDirectory(directory.resolve("staging"));
        var blocker = Files.writeString(staging.resolve("blocker"), "busy");
        var source = PagedAcousticFile.open(file, "map", 7, () -> {});
        var topology = new AcousticTopology(source, staging);
        var attached = topology.requiringNavigation();
        assertThrows(IOException.class, topology::close);
        assertThrows(IOException.class, () -> source.readPage(0));
        assertTrue(Files.exists(staging));
        Files.delete(blocker);
        attached.close();
        assertFalse(Files.exists(staging));
        Files.writeString(staging, "replacement");
        topology.close();
        assertEquals("replacement", Files.readString(staging));
        Files.delete(staging);
    }

    @Test
    void bindsIdentityAndRejectsChangedPayloadBytes() throws IOException {
        var file = directory.resolve("topology");
        var pages = connectedPages();
        PagedAcousticFile.write(file, descriptor(), pages.iterator(), () -> {});
        PagedAcousticFile.requireEncodedIdentity(file, "map", 7);
        assertThrows(IOException.class, () -> PagedAcousticFile.requireEncodedIdentity(file, "other", 7));
        assertThrows(IOException.class, () -> PagedAcousticFile.requireEncodedIdentity(file, "map", 8));
        assertThrows(IOException.class, () -> PagedAcousticFile.open(file, "other", 7, () -> {}));
        assertThrows(IOException.class, () -> PagedAcousticFile.open(file, "map", 8, () -> {}));

        try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.write(ByteBuffer.wrap(new byte[] {1}), channel.size() - 1);
        }
        try (var source = PagedAcousticFile.open(file, "map", 7, () -> {})) {
            try (var topology = new AcousticTopology(source, null)) {
                assertEquals(AcousticGeometryView.Pending.INSTANCE, topology.sampleAt(pages.getFirst().key().position(15)));
                assertNull(topology.portalAt(pages.getFirst().key().position(15)));
                assertTrue(topology.portalsInChunkOnWorker(0).isEmpty());
                assertThrows(IOException.class, () -> topology.page(1));
            }
        }
    }

    @Test
    void rejectsOutOfOrderDirectoryAndTruncatedFile() throws IOException {
        var file = directory.resolve("topology");
        var pages = connectedPages();
        assertThrows(IOException.class, () -> PagedAcousticFile.write(file, descriptor(), pages.reversed().iterator(), () -> {}));
        assertFalse(Files.exists(file));
        PagedAcousticFile.write(file, descriptor(), pages.iterator(), () -> {});
        try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.truncate(channel.size() - 1);
        }
        assertThrows(IOException.class, () -> PagedAcousticFile.open(file, "map", 7, () -> {}));
    }

    @Test
    void indexedSearchDistinguishesMissingPagesFromSettledBlockage() throws IOException {
        var store = new AcousticArtifactStore(directory.resolve("acoustics"));
        var west = new AcousticPageKey(1_500_000, 0, 0);
        var east = new AcousticPageKey(1_500_001, 0, 0);
        var start = west.position(15);
        var target = east.position(0);
        var bounds = new AcousticBounds(start.getX(), target.getX(), 0, 0, 0, 0);
        var descriptor = new PagedAcousticFile.Descriptor("map", 7, bounds, 2, 2, false, false);
        var pages = List.of(page(west, 15, 15, null), page(east, 0, 15, null));
        var binding = new AcousticValidationReceipt.Binding(UUID.randomUUID(), "map", 7, 7, "digest", false, false);
        var stage = store.stagePaged(binding, descriptor, pages.iterator(), new IoCancellation());
        Files.move(stage, store.path("map", 7));

        try (var source = store.openPaged("map", 7, directory, new IoCancellation())) {
            var resident = new PagedAcousticView(source, 256 * 1024);
            resident.load(west);
            var portals = new PortalStateTracker(List.of(), ignored -> null);
            var traversal = new IndexedAcousticTraversal(resident, portals);
            var search = new IndexedAcousticPathfinder();
            var profile = AcousticListeningProfile.PARTICIPANT;
            assertThrows(AcousticPagesPending.class,
                () -> search.search(traversal, start, AcousticMedium.AIR, AcousticMode.DAY, profile));

            var room = new net.methanium.veiled.spatial.geometry.AcousticRoomId(15);
            var collision = new PublishedRoomCollision(resident, room);
            var body = new AABB(start.getX() + .1, .1, .1, start.getX() + .4, .4, .4);
            var motion = new Vec3(1, 0, 0);
            assertEquals(Vec3.ZERO, collision.clip(body, motion));
            assertFalse(collision.accepts(body, motion));

            var ready = new java.util.ArrayList<AcousticFieldResult>();
            var worker = new java.util.ArrayDeque<Runnable>();
            var scheduler = new AcousticFieldScheduler(worker::add, ready::add, failure -> { throw new AssertionError(failure); });
            var key = new AcousticFieldKey(start, AcousticMedium.AIR, AcousticMode.DAY, profile, 0, 0);
            assertTrue(scheduler.request(new AcousticFieldRequest(key, traversal)));
            assertTrue(ready.isEmpty());
            worker.removeFirst().run();
            scheduler.drainCompleted();
            assertEquals(1, ready.getFirst().field().costAt(target));
            assertEquals(AcousticConstants.IMPASSABLE, ready.getFirst().field().costAt(target.relative(Direction.EAST)));
            assertTrue(collision.accepts(body, motion));
            scheduler.release();
            assertTrue(scheduler.workersFinished().isDone());
        }
    }

    private static List<AcousticTopologyPage> connectedPages() {
        return List.of(page(new AcousticPageKey(0, 0, 0), 15, 15, null),
            page(new AcousticPageKey(1, 0, 0), 0, 15, null));
    }

    private static PagedAcousticFile.Descriptor descriptor() {
        return new PagedAcousticFile.Descriptor("map", 7, new AcousticBounds(0, 30_000_000, 0, 32, -5_000, 5_000),
            2, 2, true, false);
    }

    private static AcousticValidationReceipt.Binding binding() {
        return new AcousticValidationReceipt.Binding(UUID.randomUUID(), "map", 7, 7, "digest", true, false);
    }

    private static PortalDescriptor door(int y, DoubleBlockHalf half) {
        return new PortalDescriptor(new BlockPos(0, y, 0), PortalKind.DOOR, Direction.EAST, AcousticMedium.AIR, half);
    }

    private static AcousticTopologyPage page(AcousticPageKey key, int cell, long room, PortalDescriptor portal) {
        var cells = new AcousticCellType[AcousticPageKey.CELL_COUNT];
        var rooms = new long[cells.length];
        Arrays.fill(cells, AcousticCellType.SOLID);
        Arrays.fill(rooms, AcousticTopologyPage.NO_ROOM);
        cells[cell] = portal == null ? AcousticCellType.AIR : AcousticCellType.PORTAL;
        rooms[cell] = room;
        return new AcousticTopologyPage(key, cells, rooms, portal == null ? List.of() : List.of(portal));
    }
}
