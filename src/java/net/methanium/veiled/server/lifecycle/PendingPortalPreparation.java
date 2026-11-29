package net.methanium.veiled.server.lifecycle;

import java.util.Set;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalAccessService;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGeometryView.KnownRoom;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.minecraft.server.level.ServerPlayer;

public final class PendingPortalPreparation implements AutoCloseable {
    private final GameSession session;
    private final PreparedMatchRuntime runtime;
    private final MatchPortalAccessService access;
    private final MatchPortalStateController states;
    private boolean transferred, closed;

    public PendingPortalPreparation(GameSession session, PreparedMatchRuntime runtime) {
        this.session = session;
        this.runtime = runtime;
        var rooms = Set.copyOf(runtime.positions().houseRooms().values());
        var plan = runtime.portalPlan();
        if (plan == null) plan = MatchPortalGeometryValidator.plan(runtime.acoustics().topology(), rooms);
        access = new MatchPortalAccessService(session, runtime.acoustics().topology(), runtime.world().level(), plan);
        access.beginPreparation();
        try { states = MatchPortalStateController.prepare(runtime.world().level(), access.ownership(), rooms, plan); }
        catch (RuntimeException | Error failure) {
            try { access.release(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public boolean step() {
        if (closed) throw new IllegalStateException("Portal preparation is closed");
        if (!states.prepareStep(32)) return false;
        states.synchronize(session.phase());
        if (!states.readyForAdoption()) return false;
        access.synchronize(states, session.phase());
        return true;
    }

    private MatchPortalAccessService.Preparation preparation(ServerPlayer player) {
        var participant = session.findPlayer(player.getUUID());
        if (participant == null) throw new IllegalArgumentException("Portal preparation recipient is outside the roster");
        var membership = runtime.acoustics().topology().lookupRoom(player.blockPosition());
        if (!(membership instanceof KnownRoom occupied)) return null;
        if (occupied.room() == null) throw new IllegalStateException("Portal preparation requires an admitted occupied room");
        return access.preparation(player, session.runtimePositions().houseRoom(participant.seatIndex()), occupied.room());
    }

    public record Readiness(int required, int received) {}
    private record PortalReadinessIdentity(boolean activated, Object projection) {}

    private net.methanium.veiled.server.connection.ClientReadinessTracker.Dependencies dependencies(ServerPlayer player,
            net.methanium.veiled.spatial.BoundaryUpdate boundary, MatchPortalAccessService.Preparation portals, boolean activated) {
        return new net.methanium.veiled.server.connection.ClientReadinessTracker.Dependencies(player.connection,
            boundary.contextId().value(), boundary.contextSequence(), boundary.boundaryRevision(),
            new PortalReadinessIdentity(activated, portals.identity()));
    }

    public boolean matchesClientReadiness(ServerPlayer player,
            net.methanium.veiled.server.spatial.SpatialBoundaryService boundaries,
            net.methanium.veiled.server.connection.ClientReadinessTracker readiness, boolean activated) {
        if (player.level() != runtime.world().level() || !states.readyForAdoption()) return false;
        var boundary = boundaries.installed(player);
        var portals = preparation(player);
        if (portals == null) {
            readiness.forget(player.getUUID());
            return false;
        }
        return boundary.isPresent() && portals.installed()
            && readiness.matches(player.getUUID(), dependencies(player, boundary.orElseThrow(), portals, activated));
    }

    public Readiness synchronizeClients(net.minecraft.server.MinecraftServer server,
            net.methanium.veiled.server.spatial.SpatialBoundaryService boundaries,
            net.methanium.veiled.server.connection.ClientReadinessTracker readiness, boolean activated) {
        int required = 0, received = 0;
        for (var participant : session.players()) {
            var player = server.getPlayerList().getPlayer(participant.id());
            participant.setConnected(player != null);
            if (player == null) continue; // Offline roster members retain roles and may rejoin the active match.
            required++;
            if (player.level() != runtime.world().level()) {
                readiness.forget(participant.id());
                continue;
            }
            var boundary = boundaries.installed(player);
            var portals = preparation(player);
            if (boundary.isEmpty() || portals == null) {
                readiness.forget(participant.id());
                continue;
            }
            var dependencies = dependencies(player, boundary.orElseThrow(), portals, activated);
            readiness.bind(participant.id(), dependencies);
            if (readiness.acknowledged(participant.id()) && portals.installed()) { received++; continue; }
            if (readiness.acknowledged(participant.id())) {
                readiness.forget(participant.id());
                readiness.bind(participant.id(), dependencies);
            }
            if (readiness.token(participant.id()) == null) {
                long token = readiness.request(participant.id());
                var loading = new net.methanium.veiled.network.payload.match.MatchClientLoadingPayload(session.matchId().value(),
                    runtime.world().level().dimension().identifier().toString(), player.blockPosition().getX() >> 4,
                    player.blockPosition().getZ() >> 4, token, boundary.orElseThrow().contextId().value(),
                    boundary.orElseThrow().contextSequence(), boundary.orElseThrow().boundaryRevision());
                if (portals.header() == null) net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, loading);
                else net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
                    new net.methanium.veiled.network.payload.match.MatchPortalLoadingPayload(loading, portals.request(),
                        portals.header(), portals.required().stream().sorted(java.util.Comparator.comparingInt(
                            net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address::x).thenComparingInt(
                            net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address::y).thenComparingInt(
                            net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address::z)).toList()));
            }
        }
        return new Readiness(required, received);
    }

    public long completed() { return states.preparationCompleted(); }
    public long total() { return states.preparationTotal(); }
    public MatchPortalAccessService access() { return access; }
    public MatchPortalStateController states() { return states; }

    public void transfer() {
        if (transferred || closed) throw new IllegalStateException("Portal preparation ownership was already transferred");
        transferred = true;
    }

    public void adopt() {
        states.adoptPrepared();
        access.adoptPrepared();
        access.synchronize(states, session.phase());
    }

    @Override public void close() {
        if (closed || transferred) return;
        closed = true;
        try { access.release(); } finally { states.release(); }
    }
}
