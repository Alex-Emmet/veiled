package net.methanium.veiled.server.lifecycle;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.session.contract.PhasePreparationRequest;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalAccessService;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController;
import net.methanium.veiled.infrastructure.world.api.MatchWorlds;
import net.methanium.veiled.infrastructure.world.preparation.ChunkPreparationHandle;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.network.payload.match.MatchClientReadyPayload;
import net.methanium.veiled.server.connection.ClientReadinessTracker;
import net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime;
import net.methanium.veiled.server.spatial.SpatialBoundaryService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class PendingPortalPreparation implements AutoCloseable {
    private final GameSession session;
    private final PreparedMatchRuntime runtime;
    private final MatchPortalAccessService access;
    private final MatchPortalStateController states;
    private final Set<Long> entranceChunks;
    private final MatchWorlds worlds;
    private final ClientReadinessTracker readiness;
    private PhasePreparationRequest initialNight;
    private record LoadingSubmission(long token, long retryTick, boolean submitted) {}
    private final Map<UUID, LoadingSubmission> loadingSubmissions = new HashMap<>();
    private final Map<UUID, ServerPlayer> destinations = new HashMap<>();
    private PhasePreparationRequest request;
    private ActivePhaseReadiness activeReadiness;
    private ChunkPreparationHandle phaseChunks;
    private RuntimeException phaseFailure;
    private boolean transferred, activated, closed;

    public PendingPortalPreparation(GameSession session, PreparedMatchRuntime runtime, MatchWorlds worlds,
            ClientReadinessTracker readiness) {
        this.session = session;
        this.runtime = runtime;
        this.worlds = worlds;
        this.readiness = readiness;
        initialNight = session.reserveInitialNightPreparation();
        var rooms = Set.copyOf(runtime.positions().houseRooms().values());
        var plan = runtime.portalPlan();
        if (plan == null) plan = MatchPortalGeometryValidator.plan(runtime.acoustics().topology(), rooms);
        entranceChunks = plan.entranceChunks();
        access = new MatchPortalAccessService(session, runtime.acoustics().topology(), runtime.world().level(), plan);
        access.beginPreparation();
        try {
            states = MatchPortalStateController.prepare(runtime.world().level(), access.ownership(), rooms, plan,
                worlds.preparationLimits());
        }
        catch (RuntimeException | Error failure) {
            try { access.release(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public boolean step() {
        if (closed) throw new IllegalStateException("Portal preparation is closed");
        states.synchronize(initialNight.target());
        if (!states.prepareStep()) return false;
        access.synchronize(states, initialNight.target());
        return true;
    }

    public record Readiness(int required, int received) {}
    private record PortalReadinessIdentity(PhasePreparationRequest phase, long occupiedChunk,
            MatchPortalAccessService.Preparation projection) {}

    private ClientReadinessTracker.Dependencies dependencies(ServerPlayer player,
            net.methanium.veiled.spatial.BoundaryUpdate boundary, MatchPortalAccessService.Preparation portals) {
        return new ClientReadinessTracker.Dependencies(player.connection,
            boundary.contextId().value(), boundary.contextSequence(), boundary.boundaryRevision(),
            new PortalReadinessIdentity(request == null && !activated ? initialNight : request,
                net.minecraft.world.level.ChunkPos.pack(player.blockPosition()), portals));
    }

    private boolean matchesClientReadiness(ServerPlayer player, SpatialBoundaryService boundaries) {
        if (player.level() != runtime.world().level()
                || ((!activated || request != null) && !states.readyForAdoption())) return false;
        var boundary = boundaries.installed(player);
        var portals = access.preparation(player);
        return boundary.isPresent() && portals != null
            && readiness.matches(player.getUUID(), dependencies(player, boundary.orElseThrow(), portals));
    }

    public void acceptClient(ServerPlayer player, MatchClientReadyPayload receipt, SpatialBoundaryService boundaries) {
        var id = player.getUUID();
        if (runtime.world().level().getServer().getPlayerList().getPlayer(id) != player
                || (activated && request == null && !destinationPending(player))
                || (activeReadiness != null && activeReadiness.disconnecting(id, player.connection))
                || !Objects.equals(readiness.token(id), receipt.token()) || !matchesClientReadiness(player, boundaries))
            return;
        var portals = access.preparation(player);
        var usability = new MatchClientReadyPayload.PortalUsability(portals.request(), portals.header().key());
        if (!Objects.equals(usability, receipt.portalUsability())) return;
        if (!readiness.accept(id, receipt.matchId(), receipt.token(), true, true, true, true)) return;
        if (activeReadiness != null) activeReadiness.acknowledge(id, player.connection, receipt.token());
        else {
            destinations.remove(id, player);
            loadingSubmissions.remove(id);
        }
    }

    public Readiness synchronizeClients(MinecraftServer server, SpatialBoundaryService boundaries) {
        int required = 0, received = 0;
        for (var participant : session.players()) {
            var player = server.getPlayerList().getPlayer(participant.id());
            participant.setConnected(player != null);
            if (player == null) {
                if (activeReadiness != null) {
                    activeReadiness.offline(participant.id());
                    readiness.forget(participant.id());
                    loadingSubmissions.remove(participant.id());
                }
                continue;
            }

            required++;
            boolean acknowledged = synchronizeClient(player, server, boundaries);
            if (acknowledged) received++;
            if (activeReadiness != null) {
                activeReadiness.observe(player.getUUID(), player.connection, readiness.token(player.getUUID()), acknowledged);
            }
        }
        return new Readiness(required, received);
    }

    private boolean synchronizeClient(ServerPlayer player, MinecraftServer server, SpatialBoundaryService boundaries) {
        var id = player.getUUID();
        if (activeReadiness != null && activeReadiness.disconnecting(id, player.connection)) return false;
        if (player.level() != runtime.world().level()) {
            readiness.forget(id);
            return false;
        }
        var boundary = boundaries.installed(player).orElse(null);
        var portals = access.preparation(player);
        if (boundary == null || portals == null) {
            readiness.forget(id);
            return false;
        }
        readiness.bind(id, dependencies(player, boundary, portals));
        if (readiness.acknowledged(id)) return true;

        long token = readiness.request(id);
        long tick = server.getTickCount();
        var submission = loadingSubmissions.get(id);
        if (submission != null && submission.token() == token && tick < submission.retryTick()) return false;

        var loading = new net.methanium.veiled.network.payload.match.MatchClientLoadingPayload(session.matchId().value(),
            runtime.world().level().dimension().identifier().toString(), player.blockPosition().getX() >> 4,
            player.blockPosition().getZ() >> 4, token, boundary.contextId().value(),
            boundary.contextSequence(), boundary.boundaryRevision());
        var payload = new net.methanium.veiled.network.payload.match.MatchPortalLoadingPayload(loading, portals.request(),
            portals.header(), portals.required().stream().sorted(java.util.Comparator.comparingInt(
                net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address::x).thenComparingInt(
                net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address::y).thenComparingInt(
                net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address::z)).toList());
        boolean submitted = submission != null && submission.token() == token && submission.submitted();
        try {
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, payload);
            submitted = true;
        }
        catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.debug("Could not submit portal readiness to {}", id, failure);
        }
        loadingSubmissions.put(id, new LoadingSubmission(token, tick + 20, submitted));
        return false;
    }

    public void destinationPlaced(ServerPlayer player) {
        var id = player.getUUID();
        if (!activated || closed || player.level() != runtime.world().level() || session.findPlayer(id) == null) return;
        destinations.put(id, player);
        readiness.forget(id);
        loadingSubmissions.remove(id);
    }

    public boolean destinationPending(ServerPlayer player) {
        return destinations.get(player.getUUID()) == player;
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
        activated = true;
    }

    public void beginPhase(PhasePreparationRequest phase) {
        if (!transferred || closed || request != null || !phase.match().equals(session.matchId()))
            throw new IllegalStateException("Portal phase preparation is not available");
        request = phase;
        var timeouts = worlds.preparationTimeouts();
        activeReadiness = new ActivePhaseReadiness(phase, System::nanoTime, timeouts.chunkLoadMillis(),
            timeouts.sessionMillis(), timeouts.activePhaseClientStallPolicy());
        initialNight = null;
        access.beginPreparation();
        states.synchronize(phase.target());
        if (!states.readyForAdoption()) phaseChunks = worlds.preparePortalChunks(runtime.world(), entranceChunks);
    }

    public void tick(MinecraftServer server, SpatialBoundaryService boundaries, ParticipantNetworkRuntime network) {
        destinations.entrySet().removeIf(entry -> {
            if (server.getPlayerList().getPlayer(entry.getKey()) == entry.getValue()
                    && entry.getValue().level() == runtime.world().level()) return false;
            readiness.forget(entry.getKey());
            loadingSubmissions.remove(entry.getKey());
            return true;
        });
        if (request != null) {
            if (phaseFailure != null) return;
            boolean chunksReady = phaseChunks == null || phaseChunks.future().isDone() && !phaseChunks.future().isCompletedExceptionally();
            boolean ready = chunksReady && states.readyForAdoption();
            if (activeReadiness.serverProgress(phaseChunks == null ? 0 : phaseChunks.completedChunks(),
                    phaseChunks == null ? 0 : phaseChunks.requiredChunks(), chunksReady, completed(), total(), ready)) {
                failPhase(new IllegalStateException("Server portal preparation stalled"));
                return;
            }
            if (ready) {
                synchronizeClients(server, boundaries);
                if (activeReadiness.disconnectsStalledClients()) disconnectStalledClients(server, boundaries, network);
            }
            return;
        }
        destinations.values().forEach(player -> synchronizeClient(player, server, boundaries));
    }

    private void disconnectStalledClients(MinecraftServer server, SpatialBoundaryService boundaries, ParticipantNetworkRuntime network) {
        var operation = activeReadiness;
        for (var id : operation.blockedClients()) {
            if (activeReadiness != operation || session.matchEnd().terminationAdmitted()) return;

            var player = server.getPlayerList().getPlayer(id);
            var loading = loadingSubmissions.get(id);
            if (player == null || loading == null || !loading.submitted() || readiness.acknowledged(id)
                    || !Objects.equals(readiness.token(id), loading.token()) || !matchesClientReadiness(player, boundaries)
                    || !net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(player,
                        net.methanium.veiled.network.payload.match.MatchPortalLoadingPayload.TYPE)) continue;

            var connection = player.connection;
            if (!operation.beginDisconnect(id, connection, loading.token())) continue;

            try {
                if (!network.disconnectStalledPhaseClient(server, player, connection)) {
                    operation.disconnectRejected(id, connection, false);
                }
            } catch (RuntimeException failure) {
                operation.disconnectRejected(id, connection, true);
                net.methanium.veiled.Veiled.LOGGER.warn("Could not disconnect stalled phase client {}", id, failure);
            }
        }
    }

    public boolean phasePrepared(PhasePreparationRequest phase, MinecraftServer server, SpatialBoundaryService boundaries) {
        requirePhase(phase);
        if (phaseFailure != null) throw phaseFailure;
        if (phaseChunks != null) {
            if (!phaseChunks.future().isDone()) return false;
            phaseChunks.future().join();
        }
        if (!states.readyForAdoption()) return false;
        for (var participant : session.players()) {
            var player = server.getPlayerList().getPlayer(participant.id());
            if (player != null && (activeReadiness.disconnecting(participant.id(), player.connection)
                    || !readiness.acknowledged(participant.id()) || !matchesClientReadiness(player, boundaries)))
                return false;
        }
        return true;
    }

    public void finishPhase(PhasePreparationRequest phase, boolean committed) {
        if (!committed && request == null && phase.equals(initialNight)) {
            access.cancelPreparation();
            initialNight = null;
            loadingSubmissions.clear();
            return;
        }
        requirePhase(phase);
        if (phaseChunks != null) {
            worlds.releasePortalChunks(runtime.world(), phaseChunks);
            phaseChunks = null;
        }
        if (committed) {
            access.adoptPrepared();
            destinations.clear();
        } else access.cancelPreparation();
        request = null;
        activeReadiness = null;
        phaseFailure = null;
        loadingSubmissions.clear();
    }

    public java.util.Optional<String> activePhaseDiagnostics() {
        return activeReadiness == null ? java.util.Optional.empty()
            : java.util.Optional.of(activeReadiness.diagnostics(phaseFailure));
    }

    public void failPhase(RuntimeException failure) {
        if (request != null && phaseFailure == null) phaseFailure = failure;
    }

    private void requirePhase(PhasePreparationRequest phase) {
        if (!phase.equals(request)) throw new IllegalStateException("Portal phase preparation was superseded");
    }

    @Override public void close() {
        if (closed || transferred) return;
        closed = true;
        try { access.release(); } finally { states.release(); }
    }
}
