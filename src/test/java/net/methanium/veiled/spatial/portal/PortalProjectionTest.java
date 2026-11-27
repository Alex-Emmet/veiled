package net.methanium.veiled.spatial.portal;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Bounds;
import net.methanium.veiled.spatial.portal.PortalProjectionPage.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

final class PortalProjectionTest {
    private final UUID connection = UUID.randomUUID(), request = UUID.randomUUID(), match = UUID.randomUUID();
    private final SpatialContextId context = SpatialContextId.create();
    private final Identifier dimension = Identifier.parse("minecraft:overworld");
    private final Address address = new Address(0, 0, 0);
    private final PortalProjectionKey key = new PortalProjectionKey(match, context, 1, 2, 3, 4);
    private final PortalInteractionSnapshotPayload snapshot = new PortalInteractionSnapshotPayload(match, dimension, 3,
        MatchPhase.FREE_DAY, false, false, List.of(new PortalInteractionSnapshotPayload.DoorInteractionRule(
            BlockPos.ZERO, Direction.EAST, Direction.EAST, true, true, false, false)));

    @Test void incompleteAndAuthenticatedEmptyPagesHaveDifferentMeaning() throws IOException {
        var cache = cache();
        var header = header(key);
        assertFalse(cache.readyFor(header, Set.of()));
        assertTrue(cache.header(connection, request, header));
        assertTrue(cache.readyFor(header, Set.of()));
        assertFalse(cache.readyFor(header, Set.of(address)));
        assertEquals(PortalProjectionCache.Availability.UNKNOWN, cache.lookup(BlockPos.ZERO).availability());
        assertEquals(List.of(address), cache.pendingRequests(8));
        assertTrue(cache.install(connection, request, page(key, Kind.GEOMETRY)).isEmpty());
        assertTrue(cache.install(connection, request, page(key, Kind.POLICY)).isEmpty());
        assertFalse(cache.readyFor(header, Set.of(address)));
        assertEquals(PortalProjectionCache.Availability.UNKNOWN, cache.lookup(BlockPos.ZERO).availability());
        assertEquals(address, cache.install(connection, request, page(key, Kind.OVERLAY)).orElseThrow());
        assertTrue(cache.readyFor(header, Set.of(address)));
        assertFalse(cache.readyFor(header(new PortalProjectionKey(match, context, 1, 2, 3, 5)), Set.of(address)));
        assertEquals(PortalProjectionCache.Availability.PROTECTED, cache.lookup(BlockPos.ZERO).availability());
        assertTrue(cache.lookup(BlockPos.ZERO).ownerOverride());
        assertEquals(PortalProjectionCache.Availability.UNPROTECTED, cache.lookup(new BlockPos(1, 0, 0)).availability());
        assertTrue(cache.pendingRequests(8).isEmpty());
    }

    @Test void audienceChangeRetainsGeometryAndRevokesOlderPermissionUntilMatchingOverlayInstalls() throws IOException {
        var cache = cache();
        cache.header(connection, request, header(key));
        for (var kind : Kind.values()) cache.install(connection, request, page(key, kind));
        var changed = new PortalProjectionKey(match, context, 1, 2, 3, 5);
        cache.header(connection, request, header(changed));
        assertEquals(PortalProjectionCache.Availability.UNKNOWN, cache.lookup(BlockPos.ZERO).availability());
        assertTrue(cache.install(connection, request, page(key, Kind.OVERLAY)).isEmpty());
        cache.install(connection, request, page(changed, Kind.OVERLAY));
        assertTrue(cache.lookup(BlockPos.ZERO).ownerOverride());

        cache.begin(connection, request, match, context, 1, dimension);
        assertTrue(cache.lookup(BlockPos.ZERO).ownerOverride());
        var freshRequest = UUID.randomUUID();
        cache.begin(connection, freshRequest, match, context, 1, dimension);
        assertFalse(cache.header(connection, request, header(changed)));
        assertEquals(PortalProjectionCache.Availability.UNKNOWN, cache.lookup(BlockPos.ZERO).availability());
    }

    @Test void wrongConnectionContextAndTamperedPagesCannotInstall() throws IOException {
        var cache = cache();
        assertFalse(cache.header(UUID.randomUUID(), request, header(key)));
        var retired = new PortalProjectionKey(match, context, 2, 20, 30, 40);
        assertFalse(cache.header(connection, request, header(retired)));
        cache.header(connection, request, header(key));
        var page = page(key, Kind.GEOMETRY);
        var bytes = page.bytes();
        bytes[bytes.length - 1] ^= 1;
        assertTrue(cache.install(connection, request, new PortalProjectionPage(key, address, Kind.GEOMETRY, bytes, List.of())).isEmpty());
        assertEquals(PortalProjectionCache.Availability.UNKNOWN, cache.lookup(BlockPos.ZERO).availability());
    }

    @Test void transportReceiptDoesNotProvePolicyInstallationAndRevocationCancelsItsOwnership() throws IOException {
        var released = new AtomicInteger();
        var channel = new Object();
        var header = header(key);
        var installation = new PortalProjectionInstallation(channel, request, header, Set.of(address), released::incrementAndGet);
        installation.transportReceived(channel, request);
        assertTrue(installation.transportReceived());
        assertEquals(PortalProjectionInstallation.State.WAITING, installation.state());
        assertEquals(0, released.get());
        assertFalse(installation.installed(new Object(), new PortalProjectionInstallation.Receipt(request, header, address)));
        installation.revalidate(new Object(), header);
        assertEquals(PortalProjectionInstallation.State.CANCELLED, installation.state());
        assertEquals(1, released.get());
        assertFalse(installation.installed(channel, new PortalProjectionInstallation.Receipt(request, header, address)));
    }

    @Test void conflictingHeadersRevokePermissionsAndCannotBeReplayed() throws IOException {
        var cache = cache();
        var header = header(key);
        cache.header(connection, request, header);
        for (var kind : Kind.values()) cache.install(connection, request, page(key, kind));
        var conflict = new PortalProjectionHeader(1, key, dimension, header.coverage(), header.geometryRoot(),
            header.policyRoot(), header.overlayRoot(), MatchPhase.FREE_DAY, true, false);
        assertFalse(cache.header(connection, request, conflict));
        assertFalse(cache.header(connection, request, header));
        assertEquals(PortalProjectionCache.Availability.UNKNOWN, cache.lookup(BlockPos.ZERO).availability());
    }

    @Test void successfulInstallationNeedsEveryNamedLocalPage() throws IOException {
        var released = new AtomicInteger();
        var channel = new Object();
        var header = header(key);
        var installation = new PortalProjectionInstallation(channel, request, header, Set.of(address), released::incrementAndGet);
        assertTrue(installation.installed(channel, new PortalProjectionInstallation.Receipt(request, header, address)));
        assertEquals(PortalProjectionInstallation.State.INSTALLED, installation.state());
        assertEquals(1, released.get());
        installation.revalidate(new Object(), header);
        assertEquals(PortalProjectionInstallation.State.CANCELLED, installation.state());
        assertEquals(1, released.get());
    }

    @Test void sparseTreesAuthenticateFarApartDoorsAndEmptyLocalCoverage() throws IOException {
        var far = new BlockPos(8_000_000, 0, 0);
        var source = new PortalInteractionSnapshotPayload(match, dimension, 3, MatchPhase.FREE_DAY, false, false,
            List.of(snapshot.doors().getFirst(), new PortalInteractionSnapshotPayload.DoorInteractionRule(
                far, Direction.EAST, Direction.EAST, false, true, false, false)));
        var tree = PortalProjectionTree.build(source);
        assertEquals(1_000_001, tree.coverage().pages());
        var header = new PortalProjectionHeader(1, key, dimension, tree.coverage(), tree.root(Kind.GEOMETRY),
            tree.root(Kind.POLICY), tree.root(Kind.OVERLAY), MatchPhase.FREE_DAY, false, false);
        var cache = cache();
        cache.header(connection, request, header);
        var empty = new BlockPos(4_000, 0, 0);
        assertEquals(PortalProjectionCache.Availability.UNKNOWN, cache.lookup(empty).availability());
        for (var kind : Kind.values()) {
            var page = tree.page(key, Address.containing(empty), kind);
            assertTrue(page.authenticated(header));
            assertTrue(page.proof().size() < 32);
            cache.install(connection, request, page);
        }
        assertEquals(PortalProjectionCache.Availability.UNPROTECTED, cache.lookup(empty).availability());
        for (var kind : Kind.values()) cache.install(connection, request, tree.page(key, Address.containing(far), kind));
        assertEquals(PortalProjectionCache.Availability.PROTECTED, cache.lookup(far).availability());
        assertFalse(cache.lookup(far).ownerOverride());
    }

    @Test void versionedPageTransportRoundTripsWithItsAuthenticatedIdentity() throws IOException {
        var tree = PortalProjectionTree.build(snapshot);
        var header = new PortalProjectionHeader(1, key, dimension, tree.coverage(), tree.root(Kind.GEOMETRY),
            tree.root(Kind.POLICY), tree.root(Kind.OVERLAY), MatchPhase.FREE_DAY, false, false);
        var payload = new net.methanium.veiled.network.payload.gameplay.spatial.PortalProjectionPayload.Page(
            request, header, tree.page(key, address, Kind.GEOMETRY));
        var buffer = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), net.minecraft.core.RegistryAccess.EMPTY);
        try {
            net.methanium.veiled.network.payload.gameplay.spatial.PortalProjectionPayload.Page.CODEC.encode(buffer, payload);
            var decoded = net.methanium.veiled.network.payload.gameplay.spatial.PortalProjectionPayload.Page.CODEC.decode(buffer);
            assertEquals(request, decoded.request());
            assertEquals(header, decoded.header());
            assertTrue(decoded.page().authenticated(header));
            assertEquals(payload.page().decode(), decoded.page().decode());
        } finally { buffer.release(); }
    }

    @Test void pagedSourceCanExceedTheHistoricalSnapshotLimit() throws IOException {
        var doors = java.util.stream.IntStream.range(0, 4_097).mapToObj(index ->
            new PortalInteractionSnapshotPayload.DoorInteractionRule(new BlockPos(index * 8, 0, 0),
                Direction.EAST, Direction.EAST, false, true, false, false)).toList();
        var source = new PortalProjectionSnapshot(match, dimension, MatchPhase.FREE_DAY, false, false, doors);
        assertThrows(IllegalArgumentException.class, () -> source.legacy(0));
        var tree = PortalProjectionTree.build(source);
        var header = new PortalProjectionHeader(1, key, dimension, tree.coverage(), tree.root(Kind.GEOMETRY),
            tree.root(Kind.POLICY), tree.root(Kind.OVERLAY), MatchPhase.FREE_DAY, false, false);
        assertTrue(tree.page(key, Address.containing(doors.getLast().lowerPosition()), Kind.GEOMETRY).authenticated(header));
    }

    @Test void duplicateRowsAreRejected() throws IOException {
        var geometry = PortalProjectionPage.Row.geometry(BlockPos.ZERO, Direction.EAST, Direction.EAST);
        var bytes = PortalProjectionPage.encode(Kind.GEOMETRY, List.of(geometry, geometry));
        assertThrows(IOException.class, () -> new PortalProjectionPage(key, address, Kind.GEOMETRY, bytes, List.of()).decode());
    }

    private PortalProjectionCache cache() {
        var cache = new PortalProjectionCache();
        cache.begin(connection, request, match, context, 1, dimension);
        return cache;
    }

    private PortalProjectionPage page(PortalProjectionKey key, Kind kind) throws IOException {
        return new PortalProjectionPage(key, address, kind, PortalProjectionRows.encode(snapshot, address, kind), List.of());
    }

    private PortalProjectionHeader header(PortalProjectionKey key) throws IOException {
        String[] roots = new String[Kind.values().length];
        for (var kind : Kind.values()) roots[kind.ordinal()] = HexFormat.of().formatHex(
            PortalProjectionPage.leaf(kind, address, 0, PortalProjectionRows.encode(snapshot, address, kind)));
        return new PortalProjectionHeader(1, key, dimension, new Bounds(address, address), roots[0], roots[1], roots[2],
            MatchPhase.FREE_DAY, false, false);
    }
}
