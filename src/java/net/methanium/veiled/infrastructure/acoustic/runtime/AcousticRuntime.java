package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.infrastructure.acoustic.geometry.RuntimeAcousticGeometry;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightMovementBoundary;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticClassifier;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticLocation;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticPlayerLocator;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSearchMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticPathTrace;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticPathfinder;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticTraversal;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;

import java.util.Collection;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

public final class AcousticRuntime {
    private static final Map<ServerLevel, java.lang.ref.WeakReference<AcousticRuntime>> runtimes = new java.util.WeakHashMap<>();
    private final ServerLevel level;
    private final AcousticTopology topology;
    private AcousticTopology runtimeTopology;
    private PortalStateTracker portals;
    private AcousticPlayerLocator locator;
    private AcousticPlayerLocator observerLocator;
    private AcousticPathfinder pathfinder;
    private IndexedAcousticTraversal indexedTraversal;
    private IndexedAcousticTraversal observerTraversal;
    private long traversalRevision = -1;
    private final Map<UUID, AcousticLocation> locations = new HashMap<>();
    private final Map<UUID, AcousticLocation> nextLocations = new HashMap<>();
    private final Map<UUID, AcousticLocation> observerLocations = new HashMap<>();
    private final Map<UUID, AcousticLocation> nextObserverLocations = new HashMap<>();
    private boolean routingDirty = true;
    private final net.methanium.veiled.spatial.SpatialContextId contextId;
    private final net.methanium.veiled.server.spatial.VoiceContributionSink routingSink;
    private final boolean ownsRoutingSink;
    private Map<UUID, Long> sampledMembershipEpochs = Map.of();
    public net.methanium.veiled.spatial.SpatialContextId contextId() { return contextId; }
    public boolean registeredPortal(BlockPos pos) { return topology.portalAt(pos) != null; }
    private final AcousticFieldCache fieldCache;
    private boolean released;
    private boolean routingRetired;
    private final Set<BlockPos> geometryChanges = new HashSet<>();
    private final AcousticChunkMembership<LevelChunk> chunkMembership;
    private Set<Long> loadedChunks;
    private AcousticMode mode = AcousticMode.DAY;
    private final String metricOwner = java.util.UUID.randomUUID().toString();
    public String cacheDiagnostics() {
        return fieldCache.diagnostics() + ", chunkProbes=" + chunkMembership.probes()
            + ", chunkSnapshots=" + chunkMembership.publications();
    }
    private volatile AcousticVoiceSnapshot voiceSnapshot = AcousticVoiceSnapshot.empty();
    private long audioPendingSince;
    private Set<UUID> ordinaryObservers = Set.of();
    private Set<UUID> adminObservers = Set.of();

    private AcousticMode lastAudibleMode;
    private TerminalAcousticPlan terminalPlan;
    private double terminalProgress;

    public void terminal(double progress, net.methanium.veiled.config.model.MatchEndAudioSettings settings) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Terminal voice requires server thread");
        if (released || routingRetired) return;
        if (terminalPlan == null) terminalPlan = new TerminalAcousticPlan(lastAudibleMode,
            settings.clearCost(), settings.outerCost(), settings.farLowPassAlpha());
        terminalProgress = Math.max(terminalProgress, Math.clamp(progress, 0, 1));
    }

    private void publishVoice() {
        if (terminalPlan == null && !voiceSnapshot.audible().isEmpty()) lastAudibleMode = mode;
        routingSink.replace(voiceSnapshot, sampledMembershipEpochs);
    }

    public AcousticRuntime(ServerLevel level, AcousticTopology topology) {
        this(level, topology, AcousticSearchMode.SYNCHRONOUS_INDEXED, Runnable::run);
    }
    public AcousticRuntime(ServerLevel level, AcousticTopology topology, AcousticSearchMode searchMode, java.util.concurrent.Executor worker) {
        this(level, topology, searchMode, worker, net.methanium.veiled.spatial.SpatialContextId.create());
    }
    private AcousticRuntime(ServerLevel level, AcousticTopology topology, AcousticSearchMode searchMode,
            java.util.concurrent.Executor worker, net.methanium.veiled.spatial.SpatialContextId contextId) {
        this(level, topology, searchMode, worker, contextId,
            net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).open(contextId).sink());
    }
    public AcousticRuntime(ServerLevel level, AcousticTopology topology, AcousticSearchMode searchMode,
            java.util.concurrent.Executor worker, net.methanium.veiled.spatial.SpatialContextId contextId,
            net.methanium.veiled.server.spatial.VoiceContributionSink routingSink) {
        this(level, topology, searchMode, worker, contextId, routingSink, true);
    }

    public static AcousticRuntime forLobby(ServerLevel level, AcousticTopology topology, AcousticSearchMode searchMode,
            java.util.concurrent.Executor worker, net.methanium.veiled.spatial.SpatialContextId contextId,
            net.methanium.veiled.server.spatial.VoiceContributionSink routingSink) {
        try (var measurement = PerformanceTimer.start(PerformanceStage.LOBBY_ACOUSTIC_BOOTSTRAP)) {
            var runtime = new AcousticRuntime(level, topology, searchMode, worker, contextId, routingSink, false);
            PerformanceRegistry.shared.add(PerformanceCounter.LOBBY_ACOUSTIC_MEMBERSHIP_PROBES,
                runtime.chunkMembership.probes());
            try {
                runtime.portals.initializeRequired();
                return runtime;
            } catch (RuntimeException failure) {
                ResourceCleanup.closeAfterFailure(runtime::release, failure);
                throw failure;
            }
        }
    }

    private AcousticRuntime(ServerLevel level, AcousticTopology topology, AcousticSearchMode searchMode,
            java.util.concurrent.Executor worker, net.methanium.veiled.spatial.SpatialContextId contextId,
            net.methanium.veiled.server.spatial.VoiceContributionSink routingSink, boolean ownsRoutingSink) {
        this.ownsRoutingSink = ownsRoutingSink;
        this.contextId = java.util.Objects.requireNonNull(contextId);
        this.routingSink = java.util.Objects.requireNonNull(routingSink);
        this.level = level;
        this.topology = topology;
        if (level != null) requireChunkThread(level);
        runtimeTopology = topology;
        fieldCache = new AcousticFieldCache(level, searchMode, worker, () -> routingDirty = true);
        var grid = topology.grid();
        chunkMembership = new AcousticChunkMembership<>(grid.minX() >> 4, grid.minZ() >> 4,
            (grid.minX() + grid.sizeX() - 1) >> 4, (grid.minZ() + grid.sizeZ() - 1) >> 4,
            (x, z) -> level.getChunkSource().getChunkNow(x, z), this::invalidateChunkRouting);
        if (level != null) chunkMembership.bootstrap();
        loadedChunks = chunkMembership.synchronizePending().loaded();
        portals = new PortalStateTracker(topology, chunkMembership);
        refreshResolvers();
        if (level != null) runtimes.put(level, new java.lang.ref.WeakReference<>(this));
    }

    enum ChunkTransition { LOAD, PROMOTION, REMOVAL }

    static void chunkChanged(ServerLevel level, LevelChunk chunk, ChunkTransition transition) {
        var runtime = chunkOwner(level);
        if (runtime == null) return;
        var position = chunk.getPos();
        if (transition == ChunkTransition.REMOVAL)
            runtime.chunkMembership.unavailable(position.x(), position.z(), chunk);
        else
            runtime.chunkMembership.mayBeAvailable(position.x(), position.z(), chunk, transition == ChunkTransition.PROMOTION);
    }

    private static AcousticRuntime chunkOwner(ServerLevel level) {
        requireChunkThread(level);
        var reference = runtimes.get(level);
        return reference == null ? null : reference.get();
    }

    private static void requireChunkThread(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic chunk lifecycle requires the server thread");
    }

    private void invalidateChunkRouting(long chunk) {
        if (released || routingRetired) return;
        portals.markChunkDirty(chunk);
        fieldCache.invalidate(true, true);
        routingDirty = true;
        traversalRevision = -1;
        markAudioIncomplete();
        voiceSnapshot = new AcousticVoiceSnapshot(voiceSnapshot.participants(), Map.of(), Set.of());
        publishVoice();
    }

    private void synchronizeChunks() {
        var update = chunkMembership.synchronizePending();
        if (!update.changed()) return;
        loadedChunks = update.loaded();
        refreshResolvers();
    }

    public static void blockChanging(ServerLevel level, BlockPos pos) {
        var reference = runtimes.get(level);
        var runtime = reference == null ? null : reference.get();
        if (runtime != null) runtime.blockChanging(pos);
    }
    public static void release(ServerLevel level) {
        var runtime = chunkOwner(level);
        if (runtime != null) runtime.release();
        else runtimes.remove(level);
    }

    public static void geometryChanging(ServerLevel level, BlockPos pos) {
        var reference = runtimes.get(level);
        var runtime = reference == null ? null : reference.get();
        if (runtime == null || runtime.released || runtime.topology.grid().index(pos) < 0) return;
        runtime.geometryChanges.add(pos.immutable());
        runtime.routingDirty = true;
        runtime.fieldCache.invalidate(true, true);
        runtime.voiceSnapshot = new AcousticVoiceSnapshot(runtime.voiceSnapshot.participants(), Map.of());
        runtime.publishVoice();
    }

    private void rebuildRuntimeGeometry() {
        if (geometryChanges.isEmpty()) return;
        runtimeTopology = RuntimeAcousticGeometry.refresh(topology, runtimeTopology, geometryChanges, level::getBlockState);
        portals = new PortalStateTracker(runtimeTopology, chunkMembership);
        refreshResolvers();
        traversalRevision = -1;
        geometryChanges.clear();
    }

    private void refreshResolvers() {
        var effective = mode == AcousticMode.NIGHT ? topology : runtimeTopology;
        var traversal = new AcousticTraversal(effective, portals);
        locator = new AcousticPlayerLocator(effective, traversal);
        observerLocator = new AcousticPlayerLocator(runtimeTopology,
            new AcousticTraversal(runtimeTopology, portals, loadedChunks), AcousticListeningProfile.OBSERVER);
        pathfinder = new AcousticPathfinder(traversal);
    }
    public void release() {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic release requires the server thread");
        if (released) return;
        retireRouting();
        fieldCache.release();
        chunkMembership.close();
        loadedChunks = Set.of();
        released = true;
        var reference = runtimes.get(level);
        if (reference != null && reference.get() == this) runtimes.remove(level);
        voiceSnapshot = AcousticVoiceSnapshot.empty();
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.gauge(
            net.methanium.veiled.debug.performance.PerformanceGauge.ACOUSTIC_FIELD_CACHE_BYTES, metricOwner, 0);
    }

    public void retireRouting() {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Voice retirement requires the server thread");
        if (routingRetired) return;
        if (ownsRoutingSink) routingSink.close();
        routingRetired = true;
    }

    public void tick(Collection<ServerPlayer> players, AcousticMode nextMode) {
        tick(players, java.util.List.of(), java.util.List.of(), nextMode);
    }

    public void tick(Collection<ServerPlayer> players, Collection<ServerPlayer> observers,
            Collection<ServerPlayer> administrators, AcousticMode nextMode) {
        tick(net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer())
            .synchronize(contextId, players.stream().filter(player -> player.level() == level).toList(),
                observers.stream().filter(player -> player.level() == level).toList(),
                administrators.stream().filter(player -> player.level() == level).toList()), nextMode);
    }

    public void tick(net.methanium.veiled.server.spatial.VoiceAudience audience, AcousticMode nextMode) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic tick requires the server thread");
        if (released || routingRetired) return;
        routingDirty |= !sampledMembershipEpochs.equals(audience.membershipEpochs());
        sampledMembershipEpochs = audience.membershipEpochs();
        var players = audience.participants();
        var observers = audience.observers();
        var administrators = audience.administrators();
        var ordinary = observers.stream().map(ServerPlayer::getUUID).collect(java.util.stream.Collectors.toUnmodifiableSet());
        var admins = administrators.stream().map(ServerPlayer::getUUID).collect(java.util.stream.Collectors.toUnmodifiableSet());
        routingDirty |= !ordinary.equals(ordinaryObservers) || !admins.equals(adminObservers);
        ordinaryObservers = ordinary;
        adminObservers = admins;
        var receivers = new java.util.ArrayList<>(players);
        receivers.addAll(observers);
        receivers.addAll(administrators);
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_RUNTIME_TICK)) {
            if (terminalPlan == null) update(players, receivers, nextMode);
            else updateTerminal(audience);
        }
    }

    private void updateTerminal(net.methanium.veiled.server.spatial.VoiceAudience audience) {
        rebuildRuntimeGeometry();
        synchronizeChunks();
        portals.tick();
        if (traversalRevision != portals.revision()) {
            fieldCache.invalidate(true, false);
            traversalRevision = portals.revision();
        }
        voiceSnapshot = terminalPlan.update(audience, topology, runtimeTopology, portals, loadedChunks, fieldCache, terminalProgress);
        publishVoice();
    }

    private void update(Collection<ServerPlayer> players, Collection<ServerPlayer> receivers, AcousticMode nextMode) {
        rebuildRuntimeGeometry();
        synchronizeChunks();
        if (mode != nextMode) {
            routingDirty = true;
            mode = nextMode;
            refreshResolvers();
            traversalRevision = -1;
            fieldCache.invalidate(true, false);
            Set<UUID> participants = new HashSet<>();
            players.forEach(player -> participants.add(player.getUUID()));
            voiceSnapshot = new AcousticVoiceSnapshot(participants, Map.of());
            publishVoice();
        }
        portals.tick();
        if (traversalRevision != portals.revision()) {
            routingDirty = true;
            fieldCache.invalidate(true, false);
            voiceSnapshot = new AcousticVoiceSnapshot(voiceSnapshot.participants(), Map.of());
            publishVoice();
            indexedTraversal = new IndexedAcousticTraversal(mode == AcousticMode.NIGHT ? topology : runtimeTopology, portals);
            observerTraversal = new IndexedAcousticTraversal(runtimeTopology, portals, loadedChunks);
            traversalRevision = portals.revision();
        }
        nextLocations.clear();
        nextObserverLocations.clear();
        Set<UUID> participants = new HashSet<>();
        players.forEach(player -> participants.add(player.getUUID()));
        for (ServerPlayer player : receivers) {
            if (player.level() != level) continue;
            AcousticLocation observerLocation = observerLocator.locate(player, mode);
            if (observerLocation != null) nextObserverLocations.put(player.getUUID(), observerLocation);
            AcousticLocation location = locator.locate(player, mode);
            if (location == null) continue;
            if (mode == AcousticMode.NIGHT) {
                AcousticRoomId physical = topology.nightRooms().roomAt(player.blockPosition());
                if (physical == null) physical = locator.physicalOverlapRoom(player, mode);
                if (physical == null || !physical.equals(topology.nightRooms().roomAt(location.pos()))) continue;
            }
            nextLocations.put(player.getUUID(), location);
        }
        locator.retainPlayers(nextLocations.keySet());
        observerLocator.retainPlayers(nextObserverLocations.keySet());
        if (!routingDirty && nextObserverLocations.equals(observerLocations) && nextLocations.equals(locations) && participants.equals(voiceSnapshot.participants())
                && voiceSnapshot.pendingSources().isEmpty()) {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_ROUTING_REUSES, 1);
            return;
        }
        locations.clear();
        locations.putAll(nextLocations);
        observerLocations.clear();
        observerLocations.putAll(nextObserverLocations);
        Set<AcousticFieldKey> current = new HashSet<>();
        locations.forEach((id, location) -> {
            if (participants.contains(id) || adminObservers.contains(id)) current.add(fieldKey(location, AcousticListeningProfile.PARTICIPANT));
        });
        if (!ordinaryObservers.isEmpty() || !adminObservers.isEmpty())
            observerLocations.forEach((id, location) -> current.add(fieldKey(location, AcousticListeningProfile.OBSERVER)));
        // Keep active fields in this tick even when the retained LRU budget cannot hold all sources.
        var activeFields = fieldCache.plan(current, runtimeTopology.grid(), indexedTraversal, observerTraversal, mode, portals.revision());
        voiceSnapshot = AcousticPairPublisher.build(participants, ordinaryObservers, adminObservers,
            Map.of(AcousticListeningProfile.PARTICIPANT, locations, AcousticListeningProfile.OBSERVER, observerLocations),
            activeFields, this::fieldKey, mode, topology);
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.gauge(
            net.methanium.veiled.debug.performance.PerformanceGauge.ACOUSTIC_FIELD_CACHE_BYTES, metricOwner, fieldCache.bytes());
        publishVoice();
        routingDirty = false;
        boolean incomplete = activeFields.size() < current.size();
        if (incomplete) markAudioIncomplete();
        if (!incomplete && audioPendingSince != 0) {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
                net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_AUDIO_PENDING, System.nanoTime() - audioPendingSince);
            audioPendingSince = 0;
        }
    }

    public AcousticRoomId locateNightRoom(ServerPlayer player) {
        if (player.level() != level) return null;
        // No voice-locator fallback: only published room membership counts here.
        BlockPos body = player.blockPosition();
        return topology.nightRooms().roomAt(body);
    }

    public boolean occupiesNightRoom(ServerPlayer player, AcousticRoomId required) {
        if (player.level() != level) return false;
        return NightMovementBoundary.belongsToRoom(topology, BlockPos.containing(player.position()), required)
            && NightMovementBoundary.belongsToRoom(topology,
                BlockPos.containing(player.position().add(0, nightBodyOffset(player), 0)), required);
    }

    public boolean movementStayedInNightRoom(Vec3 from, Vec3 to, AcousticRoomId required) {
        return NightMovementBoundary.segmentStaysInRoom(topology, from, to, required);
    }

    public static double nightBodyOffset(ServerPlayer player) {
        return Math.min(player.getBbHeight() * 0.75, player.getEyeHeight());
    }
    public AcousticTopology topology() { return topology; }
    public void blockChanging(BlockPos position) {
        if (!portals.markDirty(position)) return;
        fieldCache.invalidate(false, false);
        routingDirty = true;
        markAudioIncomplete();
        // Invalidate before the world mutation, so the voice thread cannot authorize a stale route.
        voiceSnapshot = new AcousticVoiceSnapshot(voiceSnapshot.participants(), Map.of(), java.util.Set.of());
        publishVoice();
    }
    public AcousticMode mode() { return mode; }
    private void markAudioIncomplete() {
        if (audioPendingSince == 0) audioPendingSince = System.nanoTime();
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_INCOMPLETE_SNAPSHOTS, 1);
    }
    public AcousticVoiceSnapshot voiceSnapshot() { return voiceSnapshot; }
    public long portalRevision() { return portals.revision(); }
    public PortalRuntimeState portalState(BlockPos pos) { return portals.stateAt(pos); }
    private record DiagnosticPair(AcousticListeningProfile profile, AcousticLocation source, AcousticLocation target) {}
    private DiagnosticPair diagnosticPair(UUID speaker, UUID listener) {
        var profile = ordinaryObservers.contains(listener) || adminObservers.contains(listener)
            ? AcousticListeningProfile.OBSERVER : AcousticListeningProfile.PARTICIPANT;
        var selected = profile == AcousticListeningProfile.OBSERVER ? observerLocations : locations;
        return new DiagnosticPair(profile, selected.get(speaker), selected.get(listener));
    }
    public AcousticPathTrace trace(UUID speaker, UUID listener) {
        var pair = diagnosticPair(speaker, listener);
        var profile = pair.profile();
        var source = pair.source();
        var target = pair.target();
        if (source == null || target == null) return AcousticPathTrace.blocked();
        if (profile.requiresSameNightRoom() && mode == AcousticMode.NIGHT && !sameNightRoom(source, target)) return AcousticPathTrace.blocked();
        return profile == AcousticListeningProfile.OBSERVER
            ? new AcousticPathfinder(new AcousticTraversal(runtimeTopology, portals, loadedChunks)).trace(source, target, mode, profile)
            : pathfinder.trace(source, target, mode, profile);
    }
    public int cost(UUID speaker, UUID listener) {
        var pair = diagnosticPair(speaker, listener);
        var profile = pair.profile();
        var source = pair.source();
        var target = pair.target();
        if (source == null || target == null || source.medium() != target.medium()) return AcousticConstants.IMPASSABLE;
        if (profile.requiresSameNightRoom() && mode == AcousticMode.NIGHT && !sameNightRoom(source, target)) return AcousticConstants.IMPASSABLE;
        var field = fieldCache.get(fieldKey(source, profile));
        return field == null ? AcousticConstants.IMPASSABLE : field.costAt(target.pos());
    }

    private boolean sameNightRoom(AcousticLocation source, AcousticLocation target) {
        AcousticRoomId room = topology.nightRooms().roomAt(source.pos());
        return room != null && room.equals(topology.nightRooms().roomAt(target.pos()));
    }
    private AcousticFieldKey fieldKey(AcousticLocation location, AcousticListeningProfile profile) {
        return fieldCache.key(topology.grid().index(location.pos()), location, mode, profile, portals.revision());
    }
}
