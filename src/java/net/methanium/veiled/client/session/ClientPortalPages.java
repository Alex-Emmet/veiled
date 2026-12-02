package net.methanium.veiled.client.session;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.network.payload.gameplay.spatial.PortalProjectionPayload;
import net.methanium.veiled.network.payload.match.MatchPortalLoadingPayload;
import net.methanium.veiled.spatial.portal.PortalProjectionCache;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

public final class ClientPortalPages {
    private static final PortalProjectionCache cache = new PortalProjectionCache();
    private static UUID request, connection, retiredRequest, pageConnection;
    private static PortalProjectionHeader newest;
    private static PortalProjectionPayload.Status status;
    private static MatchPortalLoadingPayload preparation;
    private static Set<Address> required = Set.of();
    private static long nextRequest;
    private static boolean active;

    private ClientPortalPages() {}

    public static void register() {
        ClientPayloadDispatch.register(PortalProjectionPayload.Header.TYPE, (payload, context) -> header(payload));
        ClientPayloadDispatch.register(PortalProjectionPayload.Page.TYPE, (payload, context) -> page(payload));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(ClientPortalPages::tick);
    }

    private static UUID connection() {
        return new UUID(ClientRoomSession.token().generation(), ClientSpatialState.connectionEpoch());
    }

    private static boolean matches(PortalProjectionHeader header) {
        return ClientSpatialState.matches(header.key().contextId(), header.key().contextSequence())
            && ClientSpatialState.context() != null
            && ClientSpatialState.context().kind() == net.methanium.veiled.spatial.SpatialContextKind.MATCH
            && ClientSpatialState.context().dimension().equals(header.dimension().toString())
            && ClientPortalPolicyState.acceptsPageMatch(header.key().matchId());
    }

    private static void header(PortalProjectionPayload.Header payload) {
        var header = payload.header();
        if (!matches(header) || payload.request().equals(retiredRequest)) return;
        var currentConnection = connection();
        boolean sameContext = newest != null && header.key().contextId().equals(newest.key().contextId())
            && header.key().contextSequence() == newest.key().contextSequence() && currentConnection.equals(connection);
        if (sameContext && header.key().audienceGeneration() < newest.key().audienceGeneration()) return;
        boolean sameRequest = payload.request().equals(request) && currentConnection.equals(connection);
        if (sameRequest && cache.currentHeader() != null && payload.status() == PortalProjectionPayload.Status.LOADING) return;
        if (sameRequest && header.equals(cache.currentHeader()) && status == PortalProjectionPayload.Status.ACTIVE
                && payload.status() == PortalProjectionPayload.Status.STAGED) return;
        if (!payload.request().equals(request) || !currentConnection.equals(connection)) {
            cache.begin(currentConnection, payload.request(), header.key().matchId(), header.key().contextId(),
                header.key().contextSequence(), header.dimension());
            request = payload.request();
            connection = currentConnection;
            preparation = null;
            required = Set.of();
        }
        active = true;
        pageConnection = currentConnection;
        newest = header;
        ClientPortalPolicyState.pageMode(header.key().matchId(), header.dimension());
        if (payload.status() != PortalProjectionPayload.Status.ACTIVE && payload.status() != PortalProjectionPayload.Status.STAGED) {
            status = payload.status();
            if (payload.status() == PortalProjectionPayload.Status.RETIRED) retiredRequest = payload.request();
            cache.clear();
            cache.begin(connection, request, header.key().matchId(), header.key().contextId(), header.key().contextSequence(), header.dimension());
            return;
        }
        if (cache.header(connection, request, header)) status = payload.status();
    }

    public static void prepare(MatchPortalLoadingPayload payload) {
        if (!matches(payload.header())) return;
        if (payload.equals(preparation) && connection().equals(connection) && payload.header().equals(cache.currentHeader())) return;
        header(new PortalProjectionPayload.Header(payload.request(), payload.header(), PortalProjectionPayload.Status.STAGED));
        if (!payload.request().equals(request) || !connection().equals(connection) || !payload.header().equals(cache.currentHeader())) return;
        preparation = payload;
        required = Set.copyOf(payload.required());
        cache.readyFor(payload.header(), required);
    }

    public static boolean prepared(MatchPortalLoadingPayload payload) {
        return payload.equals(preparation) && payload.request().equals(request) && connection().equals(connection)
            && matches(payload.header()) && cache.readyFor(payload.header(), required);
    }

    private static void page(PortalProjectionPayload.Page payload) {
        if (!active || request == null || !request.equals(payload.request()) || !connection().equals(connection)
                || !matches(payload.header()) || !payload.header().equals(cache.currentHeader())) return;
        try {
            var installed = cache.install(connection, request, payload.page());
            if (installed.isPresent() && ClientPlayNetworking.canSend(PortalProjectionPayload.Installed.TYPE))
                ClientPlayNetworking.send(new PortalProjectionPayload.Installed(request, payload.header(), installed.orElseThrow()));
        } catch (IOException invalid) {
            cache.clear();
            var key = payload.header().key();
            cache.begin(connection, request, key.matchId(), key.contextId(), key.contextSequence(), payload.header().dimension());
            net.methanium.veiled.Veiled.LOGGER.warn("Rejected portal projection page", invalid);
        }
    }

    private static void tick(Minecraft client) {
        var header = cache.currentHeader();
        if (!active || header == null || client.player == null || client.level == null || !matches(header)
                || !connection().equals(connection) || !ClientPlayNetworking.canSend(PortalProjectionPayload.Request.TYPE)) return;
        if (status == PortalProjectionPayload.Status.STAGED) {
            if (preparation == null || !preparation.request().equals(request) || !preparation.header().equals(header)) return;
            cache.readyFor(header, required);
        } else {
            for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++)
                cache.lookup(client.player.blockPosition().offset(x * 8, y * 8, z * 8));
        }
        long tick = client.level.getGameTime();
        if (tick < nextRequest) return;
        nextRequest = tick + 5;
        var addresses = cache.pendingRequests(8);
        if (!addresses.isEmpty()) ClientPlayNetworking.send(new PortalProjectionPayload.Request(request, header.key(), header.dimension(), addresses));
    }

    static boolean active() { return active; }
    static boolean usesProtocol() { return connection().equals(pageConnection); }
    static PortalProjectionHeader current() {
        var header = cache.currentHeader();
        return status == PortalProjectionPayload.Status.ACTIVE && header != null && matches(header)
            && connection().equals(connection) ? header : null;
    }
    static PortalProjectionCache.Lookup lookup(BlockPos lower) {
        return current() == null ? new PortalProjectionCache.Lookup(PortalProjectionCache.Availability.UNKNOWN, null, 0, false) : cache.lookup(lower);
    }
    static void clear() {
        cache.clear();
        request = null;
        connection = null;
        newest = null;
        status = null;
        preparation = null;
        required = Set.of();
        retiredRequest = null;
        active = false;
        nextRequest = 0;
    }
}
