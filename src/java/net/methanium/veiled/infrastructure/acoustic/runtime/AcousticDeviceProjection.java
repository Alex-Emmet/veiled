package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellPolicy;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellSource;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldRequest;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

final class AcousticDeviceProjection {
    static final int MAX_ENDPOINTS = 16;
    private static final long CACHE_BYTES = 8L * 1024 * 1024;
    private static final AcousticMode MODE = AcousticMode.DAY;
    private static final AcousticListeningProfile PROFILE = AcousticListeningProfile.PARTICIPANT;
    private static final int SEARCH_LIMIT = PROFILE.maxCost() + AcousticConstants.ROOM_BORDER_PENALTY;

    private final AcousticTopology topology;
    private final AcousticFieldCache cache;
    private Runnable invalidateRoutes;

    AcousticDeviceProjection(AcousticTopology topology, Executor worker) {
        this.topology = topology;
        cache = new AcousticFieldCache(AcousticSearchMode.ASYNCHRONOUS_INDEXED, worker, CACHE_BYTES);
    }

    void invalidate() {
        var listener = invalidateRoutes;
        if (listener == null) return;
        invalidateRoutes = null;
        listener.run();
        cache.invalidate(false, false);
        cache.reportRetention();
    }

    void release() {
        if (invalidateRoutes != null) invalidateRoutes.run();
        invalidateRoutes = null;
        cache.release();
    }

    CompletableFuture<Void> workersFinished() {
        return cache.workersFinished();
    }

    private record Endpoint(BlockPos pos, AcousticCellPolicy policy) {}
    private record Source(AcousticFieldKey key, int entryPenalty) {}

    Map<UUID, AcousticDeviceAudience> project(Map<UUID, BlockPos> devices, Runnable invalidated,
            Set<UUID> participants, Map<UUID, AcousticLocation> locations, Set<Long> loadedChunks,
            PortalStateTracker portals, IndexedAcousticTraversal traversal) {
        if (devices.isEmpty() || participants.isEmpty() || traversal == null) {
            invalidate();
            return Map.of();
        }
        invalidateRoutes = Objects.requireNonNull(invalidated);

        var sources = new HashMap<UUID, Source>();
        var requests = new ArrayList<AcousticFieldRequest>(devices.size());
        devices.forEach((id, pos) -> {
            var policy = policy(pos, loadedChunks, portals);
            if (policy.medium() == null) return;
            var key = new AcousticFieldKey(pos, policy.medium(), MODE, PROFILE, 0, traversal.portalRevision(), SEARCH_LIMIT);
            sources.put(id, new Source(key, policy.entryPenalty()));
            requests.add(new AcousticFieldRequest(key, traversal));
        });
        var fields = cache.plan(requests, traversal.portalRevision());
        cache.reportRetention();
        if (fields.isEmpty()) return Map.of();

        var targets = new HashMap<UUID, Endpoint>();
        for (UUID id : participants) {
            var location = locations.get(id);
            if (location == null) continue;
            var policy = policy(location.pos(), loadedChunks, portals);
            if (policy.medium() == location.medium()) targets.put(id, new Endpoint(location.pos(), policy));
        }
        var result = new HashMap<UUID, AcousticDeviceAudience>();
        sources.forEach((id, source) -> {
            var key = source.key();
            var field = fields.get(key);
            if (field == null) return;
            var speakers = new HashSet<UUID>();
            var listeners = new HashSet<UUID>();
            targets.forEach((player, endpoint) -> {
                if (endpoint.policy().medium() != key.medium()) return;
                int cost = field.costAt(endpoint.pos());
                if (cost == AcousticConstants.IMPASSABLE) return;
                if (cost <= PROFILE.maxCost()) listeners.add(player);
                // Reversing a path preserves its interior costs and charges entry to the other endpoint.
                if (cost + source.entryPenalty() - endpoint.policy().entryPenalty() <= PROFILE.maxCost()) speakers.add(player);
            });
            result.put(id, new AcousticDeviceAudience(speakers, listeners));
        });
        return Map.copyOf(result);
    }

    private AcousticCellPolicy policy(BlockPos pos, Set<Long> loadedChunks, PortalStateTracker portals) {
        if (!loadedChunks.contains(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4))
                || !(topology.sampleAt(pos) instanceof AcousticCellSource.Ready cell)) return AcousticCellPolicy.BLOCKED;
        var state = cell.portal() == null ? null : portals.stateAt(pos);
        return AcousticCellPolicy.cell(cell, state, MODE, PROFILE);
    }
}
