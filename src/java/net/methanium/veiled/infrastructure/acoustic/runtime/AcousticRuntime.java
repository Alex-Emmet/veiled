package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.infrastructure.acoustic.geometry.NightMovementBoundary;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;

import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticPathTrace;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticPathfinder;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticTraversal;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;
import net.methanium.veiled.server.spatial.VoiceContributionSink;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticPairProjection.Branch;

import java.util.Collection;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

public final class AcousticRuntime {
    private static final Map<ServerLevel, java.lang.ref.WeakReference<AcousticRuntime>> runtimes = new java.util.WeakHashMap<>();
    private final ServerLevel level;
    private final AcousticTopology topology;
    private final PortalStateTracker portals;
    private AcousticPlayerLocator locator;
    private AcousticPlayerLocator observerLocator;
    private AcousticPathfinder pathfinder;
    private IndexedAcousticTraversal indexedTraversal;
    private boolean retainingClassifiedProjection;
    private long retainedPortalRevision;
    private long traversalRevision = -1;
    private final Map<UUID, AcousticLocation> locations = new HashMap<>();
    private final Map<UUID, AcousticLocation> nextLocations = new HashMap<>();
    private final Map<UUID, AcousticLocation> observerLocations = new HashMap<>();
    private final Map<UUID, AcousticLocation> nextObserverLocations = new HashMap<>();
    private boolean routingDirty = true;
    private long topologyRevision;
    private final AcousticPairPublisher pairPublisher;
    private VoiceContributionSink.Permission sampledPermission;
    private final net.methanium.veiled.spatial.SpatialContextId contextId;
    private final net.methanium.veiled.server.spatial.VoiceContributionSink routingSink;
    private final boolean ownsRoutingSink;
    private Map<UUID, Long> sampledMembershipEpochs = Map.of();
    public net.methanium.veiled.spatial.SpatialContextId contextId() { return contextId; }
    public boolean registeredPortal(BlockPos pos) { return portals.descriptorAt(pos) != null; }
    public java.util.Optional<net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor> nearestPortal(BlockPos pos) {
        return portals.nearest(pos);
    }
    private final AcousticFieldCache fieldCache;
    private final AcousticDeviceProjection devices;
    private Set<UUID> deviceParticipants = Set.of();
    private final AcousticPagePreparation pages;
    private AutoCloseable artifactLease;
    private boolean released;
    private boolean routingRetired;
    private final AcousticChunkMembership<LevelChunk> chunkMembership;
    private Set<Long> loadedChunks;
    private final Set<Long> admissionChunks = new HashSet<>();
    private boolean admissionLost;
    private AcousticMode mode = AcousticMode.DAY;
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
        if (terminalPlan == null) {
            devices.invalidate();
            terminalPlan = new TerminalAcousticPlan(lastAudibleMode, settings.clearCost(), settings.outerCost(), settings.farLowPassAlpha());
            routingSink.beginTerminal();
            invalidateProjection();
        }
        if (terminalProgress < 1 && progress >= 1) pairPublisher.discardCapture();
        terminalProgress = Math.max(terminalProgress, Math.clamp(progress, 0, 1));
    }

    private void publishEmpty(AcousticVoiceSnapshot empty) {
        voiceSnapshot = empty;
        routingSink.replace(empty, sampledMembershipEpochs);
    }

    private void adoptProjection(AcousticPairPublisher.Dependencies dependencies) {
        var projection = pairPublisher.adopt(dependencies);
        if (projection == null) return;

        voiceSnapshot = projection.acoustics();
        if (terminalPlan == null && !voiceSnapshot.audible().isEmpty()) lastAudibleMode = mode;
        routingSink.replace(voiceSnapshot, sampledMembershipEpochs, dependencies.permission(), projection.sample());
    }

    private boolean retainProjection(java.util.function.Predicate<net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticDistanceField> valid) {
        var dependencies = projectionDependencies();
        var retained = pairPublisher.restrict(dependencies, valid);
        if (retained == null) {
            publishEmpty(new AcousticVoiceSnapshot(voiceSnapshot.participants(), Map.of()));
            return false;
        }
        voiceSnapshot = retained.acoustics();
        routingSink.replace(voiceSnapshot, sampledMembershipEpochs, dependencies.permission(), retained.sample());
        return true;
    }

    private void invalidateProjection() {
        retainingClassifiedProjection = false;
        routingDirty = true;
        pairPublisher.invalidate();
    }

    private AcousticPairPublisher.Dependencies projectionDependencies() {
        return new AcousticPairPublisher.Dependencies(contextId, topologyRevision, portals.revision(), sampledPermission);
    }

    public AcousticRuntime(ServerLevel level, AcousticTopology topology) {
        this(level, topology, AcousticSearchMode.SYNCHRONOUS_INDEXED, Runnable::run);
    }
    public AcousticRuntime(ServerLevel level, AcousticTopology topology, AcousticSearchMode searchMode, Executor worker) {
        this(level, topology, searchMode, worker, net.methanium.veiled.spatial.SpatialContextId.create());
    }
    private AcousticRuntime(ServerLevel level, AcousticTopology topology, AcousticSearchMode searchMode,
            Executor worker, net.methanium.veiled.spatial.SpatialContextId contextId) {
        this(level, topology, searchMode, worker, contextId,
            net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(level.getServer()).open(contextId).sink());
    }
    public AcousticRuntime(ServerLevel level, AcousticTopology topology, AcousticSearchMode searchMode,
            Executor worker, net.methanium.veiled.spatial.SpatialContextId contextId,
            net.methanium.veiled.server.spatial.VoiceContributionSink routingSink) {
        this(level, topology, searchMode, worker, contextId, routingSink, true);
    }

    public static AcousticRuntime forLobby(ServerLevel level, AcousticTopology topology, AcousticSearchMode searchMode,
            Executor worker, net.methanium.veiled.spatial.SpatialContextId contextId,
            net.methanium.veiled.server.spatial.VoiceContributionSink routingSink) {
        try (var measurement = PerformanceTimer.start(PerformanceStage.LOBBY_ACOUSTIC_BOOTSTRAP)) {
            return new AcousticRuntime(level, topology, searchMode, worker, contextId, routingSink, false);
        }
    }

    private AcousticRuntime(ServerLevel level, AcousticTopology topology, AcousticSearchMode searchMode,
            Executor worker, net.methanium.veiled.spatial.SpatialContextId contextId,
            net.methanium.veiled.server.spatial.VoiceContributionSink routingSink, boolean ownsRoutingSink) {
        this.ownsRoutingSink = ownsRoutingSink;
        this.contextId = java.util.Objects.requireNonNull(contextId);
        this.routingSink = java.util.Objects.requireNonNull(routingSink);
        this.level = level;
        this.topology = topology;
        if (level != null) requireChunkThread(level);
        pages = new AcousticPagePreparation(level, topology, worker, () -> routingDirty = true);
        pairPublisher = new AcousticPairPublisher(worker);
        fieldCache = new AcousticFieldCache(topology.paged() ? AcousticSearchMode.ASYNCHRONOUS_INDEXED : searchMode, worker);
        devices = new AcousticDeviceProjection(topology, worker);
        var bounds = topology.bounds();
        chunkMembership = new AcousticChunkMembership<>(bounds.minX() >> 4, bounds.minZ() >> 4,
            bounds.maxX() >> 4, bounds.maxZ() >> 4,
            (x, z) -> level.getChunkSource().getChunkNow(x, z), this::invalidateChunkRouting);
        loadedChunks = chunkMembership.synchronizePending().loaded();
        portals = new PortalStateTracker(topology, chunkMembership, loadedChunks, worker);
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

    public static void requestPortalGeometry(ServerLevel level, BlockPos base) {
        var runtime = chunkOwner(level);
        if (runtime == null || runtime.routingRetired || !runtime.topology.paged()) return;

        runtime.pages.requestPortalGeometry(base);
    }

    private static void requireChunkThread(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic chunk lifecycle requires the server thread");
    }

    private void invalidateChunkRouting(long chunk) {
        if (released || routingRetired) return;
        devices.invalidate();
        portals.markChunkDirty(chunk);
        if (admissionChunks.contains(chunk) && chunkMembership.observed(chunk) == null) admissionLost = true;
        topologyRevision++;
        fieldCache.invalidate(false, false);
        routingDirty = true;
        retainingClassifiedProjection = retainProjection(field -> field.unaffectedByChunk(chunk));
        retainedPortalRevision = portals.revision();
        traversalRevision = -1;
        markAudioIncomplete();
    }

    public boolean prepareMembership(java.util.Iterator<Long> required) {
        requireChunkThread(level);
        if (released || routingRetired) throw new java.util.concurrent.CancellationException("Acoustic preparation retired");
        long probesBefore = chunkMembership.probes();
        for (int count = 0; count < 32 && required.hasNext(); count++) {
            long key = required.next();
            if (admissionChunks.add(key)) chunkMembership.discoverRequired(key);
        }
        var update = chunkMembership.synchronizePending(32);
        if (!ownsRoutingSink) PerformanceRegistry.shared.add(PerformanceCounter.LOBBY_ACOUSTIC_MEMBERSHIP_PROBES,
            chunkMembership.probes() - probesBefore);
        if (update.changed()) {
            loadedChunks = update.loaded();
            refreshResolvers();
        }
        portals.tick();
        portals.requireReadable();
        if (admissionLost) throw new IllegalStateException("Required acoustic membership changed during preparation");
        if (required.hasNext() || !portals.ready()) return false;
        admissionChunks.clear();
        return true;
    }

    private void synchronizeChunks() {
        if (released || routingRetired) return;
        int examined = chunkMembership.bootstrap(32);
        var update = chunkMembership.synchronizePending(64 - examined);
        if (!update.changed()) return;
        loadedChunks = update.loaded();
        refreshResolvers();
    }

    public static void blockChanging(ServerLevel level, BlockPos pos, BlockState replacement) {
        var runtime = chunkOwner(level);
        if (runtime == null || runtime.routingRetired) return;
        if (AcousticMutationImpact.classify(level.getBlockState(pos), replacement) != AcousticMutationImpact.Impact.NONE)
            runtime.blockChanging(pos);
    }
    public static void retireRouting(ServerLevel level) {
        var runtime = chunkOwner(level);
        if (runtime != null) runtime.retireRouting();
    }
    public static void release(ServerLevel level) {
        var runtime = chunkOwner(level);
        if (runtime != null) runtime.release();
        else runtimes.remove(level);
    }

    private void refreshResolvers() {
        var traversal = new AcousticTraversal(topology, portals, loadedChunks);
        locator = new AcousticPlayerLocator(topology, traversal);
        observerLocator = new AcousticPlayerLocator(topology, traversal, AcousticListeningProfile.OBSERVER);
        pathfinder = new AcousticPathfinder(traversal);
    }
    public void release() {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic release requires the server thread");
        if (released) return;
        retireRouting();
        chunkMembership.close();
        loadedChunks = Set.of();
        released = true;
        var reference = runtimes.get(level);
        if (reference != null && reference.get() == this) runtimes.remove(level);
    }

    public void retainArtifact(AutoCloseable lease) {
        if (artifactLease != null || routingRetired) throw new IllegalStateException("Acoustic runtime artifact is already owned or retired");
        artifactLease = lease;
    }

    public CompletableFuture<Void> workersFinished() {
        return CompletableFuture.allOf(fieldCache.workersFinished(), pages.workersFinished(),
            portals.workersFinished(), pairPublisher.workersFinished(), devices.workersFinished());
    }

    public void retireRouting() {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Voice retirement requires the server thread");
        if (routingRetired) return;
        if (ownsRoutingSink) routingSink.close();
        else routingSink.replace(AcousticVoiceSnapshot.empty(), sampledMembershipEpochs);
        routingRetired = true;
        chunkMembership.close();
        voiceSnapshot = AcousticVoiceSnapshot.empty();
        pairPublisher.invalidate();
        fieldCache.release();
        devices.release();
        var lease = artifactLease;
        artifactLease = null;
        if (lease != null) workersFinished().whenComplete((ignored, failure) -> {
            try { lease.close(); }
            catch (Exception cleanup) { net.methanium.veiled.Veiled.LOGGER.warn("Acoustic runtime artifact could not be released", cleanup); }
        });
        indexedTraversal = null;
        terminalPlan = null;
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
        deviceParticipants = Set.of();
        var permission = routingSink.permission();
        boolean initialSample = sampledPermission == null;
        boolean permissionChanged = !permission.equals(sampledPermission) || !sampledMembershipEpochs.equals(audience.membershipEpochs());
        sampledPermission = permission;
        sampledMembershipEpochs = audience.membershipEpochs();
        if (permissionChanged) {
            devices.invalidate();
            invalidateProjection();
            var pending = pendingSnapshot(audience.participants());
            if (initialSample) publishEmpty(pending);
            else voiceSnapshot = pending;
            recordReadiness(true);
        }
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
        var players = new java.util.ArrayList<>(audience.participants());
        players.addAll(audience.observers());
        players.addAll(audience.administrators());
        if (!prepareProjection(players, audience.participants())) return;

        var dependencies = projectionDependencies();
        adoptProjection(dependencies);
        if (!pairPublisher.capturing() && !pairPublisher.busy()) {
            long sampledAt = pairPublisher.captureTime();
            pairPublisher.capture(terminalPlan.capture(audience, topology, portals, loadedChunks, indexedTraversal, fieldCache,
                terminalProgress), dependencies, sampledAt);
        }
        try (var ignored = PerformanceTimer.start(PerformanceStage.ACOUSTIC_TERMINAL_MIX_PUBLICATION)) {
            advanceProjection(dependencies);
        }
    }

    private void update(Collection<ServerPlayer> players, Collection<ServerPlayer> receivers, AcousticMode nextMode) {
        if (mode != nextMode) {
            devices.invalidate();
            topologyRevision++;
            invalidateProjection();
            mode = nextMode;
            refreshResolvers();
            fieldCache.invalidate(true, false);
            publishPendingPortalSampling(players);
        }
        if (!prepareProjection(receivers, players)) return;

        var dependencies = projectionDependencies();
        adoptProjection(dependencies);
        long sampledAt = pairPublisher.captureTime();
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
                AcousticRoomId physical = topology.roomAt(player.blockPosition());
                if (physical == null) physical = locator.physicalOverlapRoom(player, mode);
                if (physical == null || !physical.equals(topology.roomAt(location.pos()))) continue;
            }
            nextLocations.put(player.getUUID(), location);
        }
        if (mode == AcousticMode.DAY) deviceParticipants = participants;
        locator.retainPlayers(nextLocations.keySet());
        observerLocator.retainPlayers(nextObserverLocations.keySet());
        routingDirty |= !nextObserverLocations.equals(observerLocations) || !nextLocations.equals(locations);
        if (!routingDirty && !pairPublisher.capturing() && !pairPublisher.busy() && !pairPublisher.refreshDue(dependencies)) {
            PerformanceRegistry.shared.add(PerformanceCounter.ACOUSTIC_ROUTING_REUSES, 1);
            return;
        }
        locations.clear();
        locations.putAll(nextLocations);
        observerLocations.clear();
        observerLocations.putAll(nextObserverLocations);
        if (!pairPublisher.capturing() && !pairPublisher.busy()) {
            pairPublisher.capture(capturePairs(participants), dependencies, sampledAt);
            routingDirty = false;
        }
        advanceProjection(dependencies);
    }

    private AcousticPairPublisher.Capture capturePairs(Set<UUID> participants) {
        var participantKeys = new HashMap<UUID, AcousticFieldKey>();
        locations.forEach((id, location) -> {
            if (participants.contains(id) || adminObservers.contains(id))
                participantKeys.put(id, fieldKey(location, AcousticListeningProfile.PARTICIPANT));
        });
        var observing = new HashSet<>(ordinaryObservers);
        observing.addAll(adminObservers);
        var observerKeys = new HashMap<UUID, AcousticFieldKey>();
        if (!observing.isEmpty()) observerLocations.forEach((id, location) ->
            observerKeys.put(id, fieldKey(location, AcousticListeningProfile.OBSERVER)));

        var participantCells = AcousticFieldCache.listenerCells(locations, participants::contains);
        var observerCells = AcousticFieldCache.listenerCells(observerLocations, observing::contains);
        var current = new HashSet<>(participantKeys.values());
        current.addAll(observerKeys.values());
        var requests = current.stream().map(key -> fieldCache.request(key, indexedTraversal,
            key.profile() == AcousticListeningProfile.PARTICIPANT ? participantCells : observerCells)).toList();
        var all = new HashSet<>(participants);
        all.addAll(observing);
        boolean sameRoom = mode == AcousticMode.NIGHT;
        var branches = java.util.List.of(
            new Branch(AcousticListeningProfile.PARTICIPANT, AcousticListeningProfile.PARTICIPANT.maxCost(), sameRoom,
                AcousticPairProjection.captureEndpoints(topology, locations, sameRoom), participants, participantKeys),
            new Branch(AcousticListeningProfile.OBSERVER, AcousticListeningProfile.OBSERVER.maxCost(), false,
                AcousticPairProjection.captureEndpoints(topology, observerLocations, false), observing, observerKeys));
        return new AcousticPairPublisher.Capture(
            new AcousticPairProjection(participants, all, branches, java.util.List.of(), Map.of(), null), requests);
    }

    private void advanceProjection(AcousticPairPublisher.Dependencies dependencies) {
        pairPublisher.advance(dependencies, fieldCache);
        adoptProjection(dependencies);
        fieldCache.reportRetention();
        recordReadiness(!pairPublisher.hasFreshProjection(dependencies) || !voiceSnapshot.pendingProfiles().isEmpty());
    }

    private boolean prepareProjection(Collection<ServerPlayer> receivers, Collection<ServerPlayer> participants) {
        if (!refreshTraversal()) {
            if (retainingClassifiedProjection && portals.revision() == retainedPortalRevision
                    && pairPublisher.hasFreshProjection(projectionDependencies())) return false;
            invalidateProjection();
            publishPendingPortalSampling(participants);
            return false;
        }
        if (preparePlayerGeometry(receivers)) return true;

        var dependencies = projectionDependencies();
        adoptProjection(dependencies);
        advanceProjection(dependencies);
        if (!pairPublisher.hasFreshProjection(dependencies)) publishPendingPortalSampling(participants);
        return false;
    }

    private void publishPendingPortalSampling(Collection<ServerPlayer> players) {
        publishEmpty(pendingSnapshot(players));
        recordReadiness(true);
    }

    private static AcousticVoiceSnapshot pendingSnapshot(Collection<ServerPlayer> players) {
        Set<UUID> participants = new HashSet<>();
        Set<AcousticSourceProfile> pending = new HashSet<>();
        for (var player : players) {
            UUID id = player.getUUID();
            participants.add(id);
            pending.add(new AcousticSourceProfile(id, AcousticListeningProfile.PARTICIPANT));
            pending.add(new AcousticSourceProfile(id, AcousticListeningProfile.OBSERVER));
        }
        return new AcousticVoiceSnapshot(participants, Map.of(), pending);
    }

    private boolean refreshTraversal() {
        synchronizeChunks();
        portals.tick();
        if (!portals.ready()) return false;
        if (traversalRevision == portals.revision()) {
            retainingClassifiedProjection = false;
            return true;
        }

        devices.invalidate();
        boolean retain = retainingClassifiedProjection;
        if (!retain) {
            invalidateProjection();
            publishEmpty(new AcousticVoiceSnapshot(voiceSnapshot.participants(), Map.of()));
        }
        fieldCache.invalidate(false, false);
        if (terminalPlan == null) indexedTraversal = new IndexedAcousticTraversal(topology, portals, loadedChunks);
        else try (var ignored = PerformanceTimer.start(PerformanceStage.ACOUSTIC_TERMINAL_TRAVERSAL)) {
            indexedTraversal = new IndexedAcousticTraversal(topology, portals, loadedChunks);
        }
        traversalRevision = portals.revision();
        if (retain) {
            retainProjection(field -> field.current(indexedTraversal));
            retainingClassifiedProjection = false;
        }
        return true;
    }

    public boolean preparePlayerGeometry(Collection<ServerPlayer> players) {
        requireChunkThread(level);
        return pages.preparePlayers(players);
    }

    public AcousticRoomId locateNightRoom(ServerPlayer player) {
        if (player.level() != level) return null;
        // No voice-locator fallback: only published room membership counts here.
        BlockPos body = player.blockPosition();
        return topology.roomAt(body);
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

    /** Query after the tick samples current participant positions. */
    public Map<UUID, AcousticDeviceAudience> deviceAudience(Map<UUID, BlockPos> endpoints, Runnable invalidateRoutes) {
        requireChunkThread(level);
        if (released || routingRetired) return Map.of();
        if (endpoints.size() > AcousticDeviceProjection.MAX_ENDPOINTS)
            throw new IllegalArgumentException("Too many acoustic device endpoints");
        pages.requestDevicePages(endpoints.values());
        var traversal = terminalPlan == null && mode == AcousticMode.DAY && portals.ready()
                && traversalRevision == portals.revision() ? indexedTraversal : null;
        return devices.project(endpoints, invalidateRoutes, deviceParticipants, nextLocations, loadedChunks, portals, traversal);
    }

    public void blockChanging(BlockPos position) {
        if (released || routingRetired) return;
        if (!portals.markDirty(position)) return;
        devices.invalidate();
        topologyRevision++;
        fieldCache.invalidate(false, false);
        var affected = new HashSet<Long>();
        affected.add(ChunkPos.pack(position.getX() >> 4, position.getZ() >> 4));
        for (var direction : net.minecraft.core.Direction.values()) {
            var neighbor = position.relative(direction);
            affected.add(ChunkPos.pack(neighbor.getX() >> 4, neighbor.getZ() >> 4));
        }
        routingDirty = true;
        retainingClassifiedProjection = retainProjection(field -> affected.stream().allMatch(field::unaffectedByChunk));
        retainedPortalRevision = portals.revision();
        markAudioIncomplete();
    }
    public AcousticMode mode() { return mode; }
    private void markAudioIncomplete() {
        if (audioPendingSince == 0) audioPendingSince = System.nanoTime();
        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(
            net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_INCOMPLETE_SNAPSHOTS, 1);
    }
    private void recordReadiness(boolean incomplete) {
        if (incomplete) {
            markAudioIncomplete();
        } else if (audioPendingSince != 0) {
            PerformanceRegistry.shared.recordWall(PerformanceStage.ACOUSTIC_AUDIO_PENDING, System.nanoTime() - audioPendingSince);
            audioPendingSince = 0;
        }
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
        return pathfinder.trace(source, target, mode, profile);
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
        AcousticRoomId room = topology.roomAt(source.pos());
        return room != null && room.equals(topology.roomAt(target.pos()));
    }
    private AcousticFieldKey fieldKey(AcousticLocation location, AcousticListeningProfile profile) {
        return fieldCache.key(location, mode, profile, portals.revision());
    }
}
