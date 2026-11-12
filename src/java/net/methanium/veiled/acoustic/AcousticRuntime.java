package net.methanium.veiled.acoustic;

import java.util.Collection;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public final class AcousticRuntime {
    private static final Map<ServerLevel, java.lang.ref.WeakReference<AcousticRuntime>> runtimes = new java.util.WeakHashMap<>();
    private final ServerLevel level;
    private final AcousticTopology topology;
    private AcousticTopology runtimeTopology;
    private PortalStateTracker portals;
    private AcousticPlayerLocator locator;
    private AcousticPathfinder pathfinder;
    private final IndexedAcousticPathfinder indexedPathfinder = new IndexedAcousticPathfinder();
    private IndexedAcousticTraversal indexedTraversal;
    private long traversalRevision = -1;
    private final Map<UUID, AcousticLocation> locations = new HashMap<>();
    private final Map<UUID, AcousticLocation> nextLocations = new HashMap<>();
    private boolean routingDirty = true;
    private final net.methanium.veiled.spatial.SpatialContextId contextId;
    private final net.methanium.veiled.server.spatial.VoiceContributionSink routingSink;
    private Map<UUID, Long> sampledMembershipEpochs = Map.of();
    public net.methanium.veiled.spatial.SpatialContextId contextId() { return contextId; }
    public boolean registeredPortal(BlockPos pos) { return topology.portalAt(pos) != null; }
    private final AcousticSearchMode searchMode;
    private final AcousticFieldScheduler scheduler;
    private boolean released;
    private long geometryGeneration;
    private Set<AcousticFieldKey> wantedKeys = Set.of();
    private final Set<BlockPos> geometryChanges = new HashSet<>();
    private AcousticMode mode = AcousticMode.DAY;
    private final Map<AcousticFieldKey, IndexedAcousticDistanceField> fields = new java.util.LinkedHashMap<>(16, .75f, true);
    private static final long CACHE_BYTES = 32L * 1024 * 1024;
    private long fieldBytes;
    private final String metricOwner = java.util.UUID.randomUUID().toString();
    private long requests, hits, misses, evictions, visitedCells;
    public String cacheDiagnostics() { return "requests=" + requests + ", hits=" + hits + ", misses=" + misses
        + ", evictions=" + evictions + ", visitedCells=" + visitedCells + ", estimatedBytes=" + fieldBytes
        + ", pending=" + (scheduler == null ? 0 : scheduler.pendingCount()) + ", mode=" + searchMode; }
    private volatile AcousticVoiceSnapshot voiceSnapshot = AcousticVoiceSnapshot.empty();
    private long audioPendingSince;
    private Set<UUID> ordinaryObservers = Set.of();
    private Set<UUID> adminObservers = Set.of();

    private void publishVoice() {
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
        this.contextId = java.util.Objects.requireNonNull(contextId);
        this.routingSink = java.util.Objects.requireNonNull(routingSink);
        this.level = level;
        this.topology = topology;
        runtimeTopology = topology;
        this.searchMode = searchMode;
        portals = new PortalStateTracker(level, topology);
        var traversal = new AcousticTraversal(topology, portals);
        locator = new AcousticPlayerLocator(topology, traversal);
        pathfinder = new AcousticPathfinder(traversal);
        scheduler = searchMode == AcousticSearchMode.ASYNCHRONOUS_INDEXED ? new AcousticFieldScheduler(worker,
            task -> level.getServer().schedule(new net.minecraft.server.TickTask(level.getServer().getTickCount(), task)),
            this::fieldReady, failure -> net.methanium.veiled.Veiled.LOGGER.debug("Acoustic field search unavailable", failure)) : null;
        runtimes.put(level, new java.lang.ref.WeakReference<>(this));
    }

    public static void blockChanging(ServerLevel level, BlockPos pos) {
        var reference = runtimes.get(level);
        var runtime = reference == null ? null : reference.get();
        if (runtime != null) runtime.blockChanging(pos);
    }
    public static void release(ServerLevel level) {
        var reference = runtimes.get(level);
        var runtime = reference == null ? null : reference.get();
        if (runtime != null) runtime.release();
        else runtimes.remove(level);
    }

    public static void geometryChanging(ServerLevel level, BlockPos pos) {
        var reference = runtimes.get(level);
        var runtime = reference == null ? null : reference.get();
        if (runtime == null || runtime.released || runtime.topology.grid().index(pos) < 0) return;
        runtime.geometryGeneration++;
        runtime.wantedKeys = Set.of();
        runtime.geometryChanges.add(pos.immutable());
        runtime.routingDirty = true;
        runtime.fields.clear();
        runtime.fieldBytes = 0;
        if (runtime.scheduler != null) runtime.scheduler.cancelPending();
        runtime.voiceSnapshot = new AcousticVoiceSnapshot(runtime.voiceSnapshot.participants(), Map.of());
        runtime.publishVoice();
    }

    private void rebuildRuntimeGeometry() {
        if (geometryChanges.isEmpty()) return;
        var grid = runtimeTopology.grid().mutableCopy();
        var descriptors = new java.util.ArrayList<>(runtimeTopology.portals());
        var classifier = new AcousticClassifier();
        for (var pos : geometryChanges) {
            var state = level.getBlockState(pos);
            var type = classifier.classify(state);
            grid.set(grid.index(pos), type);
            descriptors.removeIf(portal -> portal.position().equals(pos));
            if (type == AcousticCellType.PORTAL) descriptors.add(PortalDescriptor.capture(pos, state));
        }
        runtimeTopology = topology.withRuntimeGeometry(grid, descriptors);
        portals = new PortalStateTracker(level, runtimeTopology);
        refreshResolvers();
        traversalRevision = -1;
        geometryChanges.clear();
    }

    private void refreshResolvers() {
        var effective = mode == AcousticMode.NIGHT ? topology : runtimeTopology;
        var traversal = new AcousticTraversal(effective, portals);
        locator = new AcousticPlayerLocator(effective, traversal);
        pathfinder = new AcousticPathfinder(traversal);
    }
    public void release() {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic release requires the server thread");
        if (released) return;
        released = true;
        wantedKeys = Set.of();
        var reference = runtimes.get(level);
        if (reference != null && reference.get() == this) runtimes.remove(level);
        if (scheduler != null) scheduler.release();
        fields.clear(); fieldBytes = 0;
        voiceSnapshot = AcousticVoiceSnapshot.empty();
        routingSink.close();
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.gauge(
            net.methanium.veiled.debug.performance.PerformanceGauge.ACOUSTIC_FIELD_CACHE_BYTES, metricOwner, 0);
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
            update(players, receivers, nextMode);
        }
    }

    private void update(Collection<ServerPlayer> players, Collection<ServerPlayer> receivers, AcousticMode nextMode) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic tick requires the server thread");
        if (released) return;
        rebuildRuntimeGeometry();
        if (mode != nextMode) {
            wantedKeys = Set.of();
            routingDirty = true;
            mode = nextMode;
            refreshResolvers();
            traversalRevision = -1;
            fields.clear();
            if (scheduler != null) scheduler.cancelPending();
            fieldBytes = 0;
            Set<UUID> participants = new HashSet<>();
            players.forEach(player -> participants.add(player.getUUID()));
            voiceSnapshot = new AcousticVoiceSnapshot(participants, Map.of());
            publishVoice();
        }
        portals.tick();
        if (traversalRevision != portals.revision()) {
            wantedKeys = Set.of();
            routingDirty = true;
            if (scheduler != null) scheduler.cancelPending();
            fields.clear(); fieldBytes = 0;
            voiceSnapshot = new AcousticVoiceSnapshot(voiceSnapshot.participants(), Map.of());
            publishVoice();
            indexedTraversal = new IndexedAcousticTraversal(mode == AcousticMode.NIGHT ? topology : runtimeTopology, portals);
            traversalRevision = portals.revision();
        }
        nextLocations.clear();
        Set<UUID> participants = new HashSet<>();
        players.forEach(player -> participants.add(player.getUUID()));
        for (ServerPlayer player : receivers) {
            if (player.level() != level) continue;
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
        if (!routingDirty && nextLocations.equals(locations) && participants.equals(voiceSnapshot.participants())
                && voiceSnapshot.pendingSources().isEmpty()) {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_ROUTING_REUSES, 1);
            return;
        }
        locations.clear();
        locations.putAll(nextLocations);
        Set<AcousticFieldKey> current = new HashSet<>();
        locations.forEach((id, location) -> {
            if (participants.contains(id) || adminObservers.contains(id)) current.add(fieldKey(location));
        });
        wantedKeys = Set.copyOf(current);
        if (scheduler != null) scheduler.retainOnly(wantedKeys);
        // Keep active fields in this tick even when the retained LRU budget cannot hold all sources.
        Map<AcousticFieldKey, IndexedAcousticDistanceField> activeFields = new HashMap<>();
        for (var key : current.stream().sorted(java.util.Comparator.comparingInt(AcousticFieldKey::sourceIndex)
                .thenComparing(AcousticFieldKey::medium)).toList()) {
            requests++;
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_SEARCH_REQUESTS, 1);
            var field = fields.get(key);
            if (field != null) {
                hits++;
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                    net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_CACHE_HITS, 1);
            }
            else {
                misses++;
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                    net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_CACHE_MISSES, 1);
                if (scheduler != null) {
                    scheduler.request(new AcousticFieldRequest(key, runtimeTopology.grid(), indexedTraversal));
                    continue;
                }
                field = indexedPathfinder.search(runtimeTopology.grid(), indexedTraversal, key.sourceIndex(), key.medium(), key.mode());
                retainField(key, field);
            }
            activeFields.put(key, field);
        }
        Map<UUID, Set<UUID>> audible = new HashMap<>();
        Set<UUID> pendingSources = new HashSet<>();
        locations.forEach((speaker, source) -> {
            if (!participants.contains(speaker) && !adminObservers.contains(speaker)) return;
            var field = activeFields.get(fieldKey(source));
            Set<UUID> listeners = new HashSet<>();
            if (field == null) { pendingSources.add(speaker); audible.put(speaker, listeners); return; }
            locations.forEach((listener, target) -> {
                if (speaker.equals(listener)) return;
                if (source.medium() != target.medium()) return;
                if (mode == AcousticMode.NIGHT && !sameNightRoom(source, target)) return;
                if (field.costAt(target.pos()) <= AcousticConstants.MAX_HEARING_COST)
                    listeners.add(listener);
            });
            audible.put(speaker, listeners);
        });
        voiceSnapshot = new AcousticVoiceSnapshot(participants, audible, pendingSources);
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.gauge(
            net.methanium.veiled.debug.performance.PerformanceGauge.ACOUSTIC_FIELD_CACHE_BYTES, metricOwner, fieldBytes);
        publishVoice();
        routingDirty = false;
        boolean incomplete = activeFields.size() < current.size();
        if (incomplete) {
            if (audioPendingSince == 0) audioPendingSince = System.nanoTime();
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_INCOMPLETE_SNAPSHOTS, 1);
        }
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
        wantedKeys = Set.of();
        if (scheduler != null) scheduler.cancelPending();
        routingDirty = true;
        if (audioPendingSince == 0) audioPendingSince = System.nanoTime();
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_INCOMPLETE_SNAPSHOTS, 1);
        // Invalidate before the world mutation, so the voice thread cannot authorize a stale route.
        voiceSnapshot = new AcousticVoiceSnapshot(voiceSnapshot.participants(), Map.of(), voiceSnapshot.participants());
        publishVoice();
    }
    public AcousticMode mode() { return mode; }
    public AcousticVoiceSnapshot voiceSnapshot() { return voiceSnapshot; }
    public long portalRevision() { return portals.revision(); }
    public PortalRuntimeState portalState(BlockPos pos) { return portals.stateAt(pos); }
    public AcousticPathTrace trace(UUID speaker, UUID listener) {
        var source = locations.get(speaker);
        var target = locations.get(listener);
        if (source == null || target == null) return AcousticPathTrace.blocked();
        if (mode == AcousticMode.NIGHT && !sameNightRoom(source, target)) return AcousticPathTrace.blocked();
        return pathfinder.trace(source, target, mode);
    }
    public int cost(UUID speaker, UUID listener) {
        var source = locations.get(speaker);
        var target = locations.get(listener);
        if (source == null || target == null || source.medium() != target.medium()) return AcousticConstants.IMPASSABLE;
        if (mode == AcousticMode.NIGHT && !sameNightRoom(source, target)) return AcousticConstants.IMPASSABLE;
        var field = fields.get(fieldKey(source));
        return field == null ? AcousticConstants.IMPASSABLE : field.costAt(target.pos());
    }

    private boolean sameNightRoom(AcousticLocation source, AcousticLocation target) {
        AcousticRoomId room = topology.nightRooms().roomAt(source.pos());
        return room != null && room.equals(topology.nightRooms().roomAt(target.pos()));
    }
    private AcousticFieldKey fieldKey(AcousticLocation location) {
        return new AcousticFieldKey(topology.grid().index(location.pos()), location.medium(), mode, geometryGeneration, portals.revision());
    }
    private void fieldReady(AcousticFieldResult result) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Field completion requires server thread");
        var key = result.key();
        if (released || key.geometryGeneration() != geometryGeneration || key.portalRevision() != portals.revision()
                || key.mode() != mode || !wantedKeys.contains(key)) return;
        retainField(key, result.field());
    }
    private void retainField(AcousticFieldKey key, IndexedAcousticDistanceField field) {
        routingDirty = true;
        visitedCells += field.visitedCells();
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_NODES_VISITED, field.visitedCells());
        if (field.estimatedBytes() > CACHE_BYTES) return;
        var previous = fields.put(key, field);
        if (previous != null) fieldBytes -= previous.estimatedBytes();
        fieldBytes += field.estimatedBytes();
        while (fieldBytes > CACHE_BYTES) {
            var oldest = fields.entrySet().iterator();
            fieldBytes -= oldest.next().getValue().estimatedBytes(); oldest.remove(); evictions++;
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
                net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_CACHE_EVICTIONS, 1);
        }
    }
}
