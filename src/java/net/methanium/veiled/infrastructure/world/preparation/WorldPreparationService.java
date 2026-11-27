package net.methanium.veiled.infrastructure.world.preparation;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntConsumer;
import java.util.function.LongPredicate;
import net.methanium.veiled.debug.performance.PerformanceGauge;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.validation.TerrainProbe;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;

public final class WorldPreparationService {
    private static final int PREPARATION_TICKET_RADIUS = 0;
    private static TicketType preparationTicket;
    private final java.util.Map<ServerLevel, java.util.Map<Long, Integer>> ticketOwners = new java.util.IdentityHashMap<>();
    private PreparationLimits limits;
    private net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor workers;
    private final ArrayDeque<ChunkLoadQueue> queues = new ArrayDeque<>();
    private final java.util.Set<PreparedChunkLease> retiring = new java.util.LinkedHashSet<>();
    private final java.util.Set<PreparedChunkLease> leases = new java.util.HashSet<>();
    private final CompletableFuture<Void> closed = new CompletableFuture<>();
    private final String metricOwner = java.util.UUID.randomUUID().toString();
    private ChunkLoadQueue.TickBudget chunkBudget;
    private int residentTickets;
    private boolean closing;

    public void configure(PreparationLimits limits,
            net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor workers) {
        if (!queues.isEmpty()) throw new IllegalStateException("Chunk preparation already started");
        this.limits = limits;
        this.workers = workers;
        chunkBudget = new ChunkLoadQueue.TickBudget(limits.chunkSubmissionsPerTick(), limits.chunkCompletionsPerTick(),
            limits.chunkNanosPerTick(), System::nanoTime);
    }

    public void tick(long serverTick) {
        if (chunkBudget.start(serverTick) && queues.size() > 1) queues.addLast(queues.removeFirst());
        long outstanding = 0;
        for (var queue : List.copyOf(queues)) {
            queue.tick(serverTick);
            if (queue.future().isDone() && queue.settled()) queues.remove(queue);
            outstanding += queue.outstanding();
        }
        int remaining = limits.chunkReleasesPerTick();
        var releases = retiring.iterator();
        while (releases.hasNext() && remaining > 0) {
            var lease = releases.next();
            remaining -= lease.retire(remaining);
            if (!lease.retiring()) releases.remove();
            if (lease.released()) leases.remove(lease);
        }
        PerformanceRegistry.shared.gauge(PerformanceGauge.WORLD_PREPARATION_OUTSTANDING_LOADS, metricOwner, outstanding);
        PerformanceRegistry.shared.gauge(PerformanceGauge.WORLD_PREPARATION_RESIDENT_TICKETS, metricOwner, residentTickets);
        if (closing && queues.isEmpty() && leases.isEmpty()) closed.complete(null);
    }

    public CompletableFuture<Void> close() {
        closing = true;
        for (var queue : java.util.List.copyOf(queues)) queue.cancel();
        for (var lease : java.util.List.copyOf(leases)) lease.release();
        if (queues.isEmpty() && leases.isEmpty()) closed.complete(null);
        return closed.copy();
    }

    public WorldPreparationService() { this(8); }
    public WorldPreparationService(int maxOutstanding) {
        if (maxOutstanding <= 0 || maxOutstanding > 1024) throw new IllegalArgumentException("Invalid outstanding chunk limit");
        configure(new PreparationLimits(maxOutstanding, 2, 2_000_000, 128, 2_000_000), null);
    }

    public static void initialize() {
        if (preparationTicket != null) return;
        preparationTicket = net.minecraft.core.Registry.register(net.minecraft.core.registries.BuiltInRegistries.TICKET_TYPE,
            net.methanium.veiled.Veiled.id("world_preparation"), new TicketType(TicketType.NO_TIMEOUT,
                TicketType.FLAG_LOADING | TicketType.FLAG_KEEP_DIMENSION_ACTIVE));
    }
    public PositionRegion prepareNewEditor(ServerLevel level, PositionRegion preferredOrigin) {
        if (preferredOrigin == null) preferredOrigin = new PositionRegion(0.5, 64, 0.5, 0, 0, 1.5);
        int x = Mth.floor(preferredOrigin.x());
        int z = Mth.floor(preferredOrigin.z());
        level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z));
        int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        double y = surfaceY > level.getMinY() ? surfaceY + 1.0 : preferredOrigin.y();
        if (surfaceY <= level.getMinY()) {
            BlockPos floor = BlockPos.containing(x, preferredOrigin.y() - 1, z);
            level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
            y = floor.getY() + 1;
        }
        return new PositionRegion(x + 0.5, y, z + 0.5, preferredOrigin.yaw(), preferredOrigin.pitch(),
            preferredOrigin.radius());
    }

    public ChunkPreparationHandle prepareNewEditorAsync(ServerLevel level, PositionRegion origin) {
        if (origin == null) origin = new PositionRegion(0.5, 64, 0.5, 0, 0, 1.5);
        return loadChunks(level, Set.of(ChunkPos.pack(
            SectionPos.blockToSectionCoord(Mth.floor(origin.x())),
            SectionPos.blockToSectionCoord(Mth.floor(origin.z())))));
    }

    private ChunkPreparationHandle loadChunks(ServerLevel level, Set<Long> requiredChunks) {
        return loadChunks(level, requiredChunks, pos -> level.getChunkSource().addTicketAndLoadWithRadius(
            preparationTicket, pos, PREPARATION_TICKET_RADIUS));
    }

    ChunkPreparationHandle loadChunks(ServerLevel level, Set<Long> requiredChunks,
            java.util.function.Function<ChunkPos, CompletableFuture<?>> request) {
        return loadChunks(level, requiredChunks.stream().sorted().toList(), request);
    }

    private ChunkPreparationHandle loadChunks(ServerLevel level, java.util.List<Long> requiredChunks,
            java.util.function.Function<ChunkPos, CompletableFuture<?>> request) {
        return loadChunks(level, requiredChunks, request, ignored -> {});
    }
    private ChunkPreparationHandle loadChunks(ServerLevel level, java.util.List<Long> requiredChunks,
            java.util.function.Function<ChunkPos, CompletableFuture<?>> request, java.util.function.LongConsumer onChunkReady) {
        return loadChunks(level, requiredChunks, request, onChunkReady, ignored -> {});
    }

    private ChunkPreparationHandle loadChunks(ServerLevel level, java.util.List<Long> requiredChunks,
            java.util.function.Function<ChunkPos, CompletableFuture<?>> request, java.util.function.LongConsumer onChunkReady,
            IntConsumer outstandingChanged) {
        return loadChunks(level, new ChunkLoadQueue.Source() {
            private final java.util.Iterator<Long> chunks = requiredChunks.iterator();
            @Override public Long poll() { return chunks.hasNext() ? chunks.next() : null; }
            @Override public boolean exhausted() { return !chunks.hasNext(); }
        }, () -> requiredChunks.size(), request, onChunkReady, outstandingChanged, ignored -> false);
    }

    private ChunkPreparationHandle loadPlan(ServerLevel level, ChunkPlanIdentity identity, ChunkPlanReader reader,
            java.util.function.Function<ChunkPos, CompletableFuture<?>> request,
            java.util.function.Consumer<ChunkPlanPage> admitted, java.util.function.LongConsumer ready,
            IntConsumer outstanding, LongPredicate releaseWhenReady) {
        if (workers == null || closing) throw new IllegalStateException("Chunk planning worker is not available");
        var produced = new java.util.concurrent.atomic.AtomicLong();
        var source = new PagedChunkSource(identity, reader, workers, limits.chunkCandidateBudget(), limits.chunkPageSize(),
            limits.chunkAdmittedPages(), page -> {
            produced.updateAndGet(value -> Math.addExact(value, page.entries().size()));
            admitted.accept(page);
        });
        return loadChunks(level, source, () -> source.exhausted() ? produced.get() : 0,
            request, ready, outstanding, releaseWhenReady);
    }

    private ChunkPreparationHandle loadChunks(ServerLevel level, ChunkLoadQueue.Source source,
            java.util.function.LongSupplier requiredChunks,
            java.util.function.Function<ChunkPos, CompletableFuture<?>> request,
            java.util.function.LongConsumer onChunkReady, IntConsumer outstandingChanged, LongPredicate releaseWhenReady) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Chunk preparation requires server thread");
        if (closing) throw new IllegalStateException("Chunk preparation is closing");
        Set<Long> added = new HashSet<>();
        var completed = new java.util.concurrent.atomic.AtomicLong();
        var lease = new PreparedChunkLease(level, added, PREPARATION_TICKET_RADIUS,
            packed -> releaseTicket(level, packed), retiring::add);
        leases.add(lease);
        var result = new CompletableFuture<PreparedChunkLease>();
        long started = System.nanoTime();
        var queue = new ChunkLoadQueue(source, limits.outstandingChunks(), chunkBudget,
            task -> level.getServer().schedule(new net.minecraft.server.TickTask(level.getServer().getTickCount(), task)),
            packed -> {
                var owners = ticketOwners.computeIfAbsent(level, ignored -> new java.util.HashMap<>());
                if (owners.merge(packed, 1, Math::addExact) == 1) residentTickets++;
                added.add(packed);
            }, packed -> {
                ChunkPos pos = new ChunkPos(ChunkPos.getX(packed), ChunkPos.getZ(packed));
                return request.apply(pos).thenAccept(chunkResult -> {
                    if (chunkResult instanceof ChunkResult<?> chunk && !chunk.isSuccess())
                        throw new IllegalStateException("Could not prepare map chunk " + pos + ": " + chunk.getError());
                });
            }, () -> completed.updateAndGet(Math::incrementExact), packed -> {
                if (releaseWhenReady.test(packed)) lease.releaseChunk(packed);
                onChunkReady.accept(packed);
            }, outstandingChanged);
        queues.add(queue);
        queue.future().whenComplete((ignored, failure) -> {
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
                net.methanium.veiled.debug.performance.PerformanceStage.CHUNK_PREPARE, System.nanoTime() - started);
            if (failure != null) {
                lease.release();
                result.completeExceptionally(failure);
            } else result.complete(lease);
        });
        result.whenCompleteAsync((ignored, failure) -> {
            if (failure != null) { queue.cancel(); lease.release(); }
        }, level.getServer());
        return new ChunkPreparationHandle(requiredChunks, completed, lease, result, queue::cancel, queue.settlement(), source::examinedCandidates);
    }

    int ticketOwnerCount(ServerLevel level) {
        return ticketOwners.getOrDefault(level, java.util.Map.of()).values().stream().mapToInt(Integer::intValue).sum();
    }

    private void releaseTicket(ServerLevel level, long packed) {
        var owners = ticketOwners.get(level);
        int remaining = owners.get(packed) - 1;
        if (remaining > 0) owners.put(packed, remaining);
        else {
            level.getChunkSource().removeTicketWithRadius(preparationTicket,
                new ChunkPos(ChunkPos.getX(packed), ChunkPos.getZ(packed)), PREPARATION_TICKET_RADIUS);
            owners.remove(packed);
            residentTickets--;
        }
        if (owners.isEmpty()) ticketOwners.remove(level);
    }

    public ChunkPreparationHandle prepareAcousticAreaAsync(ServerLevel level, MapDefinition map) {
        var identity = new ChunkPlanIdentity(java.util.UUID.randomUUID().toString(), 0);
        return loadPlan(level, identity, planMatchChunks(map).reader(identity),
            pos -> level.getChunkSource().addTicketAndLoadWithRadius(preparationTicket, pos, PREPARATION_TICKET_RADIUS),
            ignored -> {}, ignored -> {}, ignored -> {}, ignored -> false);
    }
    public ChunkPreparationHandle prepareRequiredChunks(ServerLevel level, Set<Long> chunks) { return loadChunks(level, chunks); }

    LobbyChunkPlan planLobbyChunks(MapDefinition map, AcousticTopology topology) {
        var portalChunks = new HashSet<Long>();
        topology.forEachPortal(() -> {}, portal -> {
            var position = portal.position();
            portalChunks.add(ChunkPos.pack(position.getX() >> 4, position.getZ() >> 4));
        });
        return planLobbyChunks(map, portalChunks);
    }

    static LobbyChunkPlan planLobbyChunks(MapDefinition map, Set<Long> portalChunks) {
        var validation = new HashSet<>(TerrainProbe.validationChunks(map.daySpawn()));
        for (var location : map.spatial().locations()) {
            validation.addAll(TerrainProbe.validationChunks(location.target()));
        }

        var residency = new HashSet<>(TerrainProbe.standingChunks(map.daySpawn()));
        residency.addAll(portalChunks);

        return new LobbyChunkPlan(validation, residency, map.playArea());
    }

    LobbyChunkPreparation prepareLobby(ServerLevel level, LobbyChunkPlan plan) {
        return prepareLobby(level, plan, pos -> level.getChunkSource().addTicketAndLoadWithRadius(
            preparationTicket, pos, PREPARATION_TICKET_RADIUS));
    }

    LobbyChunkPreparation prepareLobby(ServerLevel level, LobbyChunkPlan plan,
            java.util.function.Function<ChunkPos, CompletableFuture<?>> request) {
        long started = System.nanoTime();
        String metricOwner = java.util.UUID.randomUUID().toString();
        IntConsumer outstanding = count -> PerformanceRegistry.shared.gauge(PerformanceGauge.LOBBY_CHUNK_LOADS,
            metricOwner, count);
        var required = loadChunks(level, plan.beforeAdmission().stream().sorted().toList(), request,
            ignored -> {}, outstanding);
        return new LobbyChunkPreparation(plan, required,
            () -> {
                var identity = new ChunkPlanIdentity(java.util.UUID.randomUUID().toString(), 0);
                return loadPlan(level, identity, plan.backgroundReader(identity), request,
                    ignored -> {}, ignored -> {}, outstanding, ignored -> true);
            }, started);
    }

    public ChunkPreparationHandle prepareMatch(ServerLevel level, MapDefinition map) {
        return prepareAcousticAreaAsync(level, map);
    }

    public MatchChunkPreparation prepareMatchStaged(ServerLevel level, MapDefinition map) {
        return prepareMatchStaged(level, planMatchChunks(map), pos -> level.getChunkSource().addTicketAndLoadWithRadius(
            preparationTicket, pos, PREPARATION_TICKET_RADIUS));
    }
    MatchChunkPreparation prepareMatchStaged(ServerLevel level, MatchChunkPlan plan,
            java.util.function.Function<ChunkPos, CompletableFuture<?>> request) {
        long started = System.nanoTime();
        var tracker = new ChunkReadinessTracker();
        tracker.readiness().initialReady().whenComplete((ignored, failure) -> net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
            net.methanium.veiled.debug.performance.PerformanceStage.CHUNK_INITIAL_READINESS, System.nanoTime() - started));
        tracker.readiness().phaseReady().whenComplete((ignored, failure) -> net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
            net.methanium.veiled.debug.performance.PerformanceStage.CHUNK_PHASE_READINESS, System.nanoTime() - started));
        tracker.readiness().allReady().whenComplete((ignored, failure) -> net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
            net.methanium.veiled.debug.performance.PerformanceStage.CHUNK_BACKGROUND_PREPARE, System.nanoTime() - started));
        var identity = new ChunkPlanIdentity(java.util.UUID.randomUUID().toString(), 0);
        var handle = loadPlan(level, identity, plan.reader(identity), request, tracker::admitted, tracker::completed,
            ignored -> {}, chunk -> !plan.initialPositions().contains(chunk) && !plan.phasePositions().contains(chunk));
        handle.future().whenComplete((ignored, failure) -> { if (failure != null) tracker.fail(failure); });
        return new MatchChunkPreparation(tracker.readiness(), handle, plan.initialPositions());
    }

    public MatchChunkPlan planMatchChunks(MapDefinition map) {
        Set<Long> initial = new HashSet<>(), phase = new HashSet<>();
        add(initial, map.daySpawn());
        for (var slot : map.playerSlots()) {
            if (slot == null) continue;
            add(initial, slot.house());
            add(phase, slot.meetingSeat());
        }
        add(phase, map.meetingArea());
        for (var position : map.executionPositions()) add(phase, position);
        phase.removeAll(initial);
        Iterable<Long> background = () -> map.spatial().locations().stream().map(location -> location.target())
            .filter(java.util.Objects::nonNull).map(position -> {
            return ChunkPos.pack(SectionPos.blockToSectionCoord(Mth.floor(position.x())),
                SectionPos.blockToSectionCoord(Mth.floor(position.z())));
        }).iterator();
        return new MatchChunkPlan(initial, phase, background, map.playArea());
    }

    public ChunkPreparationHandle preparePreviewAsync(ServerLevel level, MapDefinition map) {
        return prepareNewEditorAsync(level, map.daySpawn());
    }

    Set<Long> matchChunks(MapDefinition map) {
        Set<Long> chunks = new HashSet<>();
        addPlayArea(chunks, map.playArea());
        add(chunks, map.daySpawn());
        for (var location : map.spatial().locations()) add(chunks, location.target());
        add(chunks, map.meetingArea());
        for (var slot : map.playerSlots()) {
            if (slot == null) continue;
            add(chunks, slot.house());
            add(chunks, slot.meetingSeat());
        }
        for (PositionRegion region : map.executionPositions()) add(chunks, region);
        return Set.copyOf(chunks);
    }

    private static void add(Set<Long> chunks, PositionRegion region) {
        if (region == null) return;
        int x = SectionPos.blockToSectionCoord(Mth.floor(region.x()));
        int z = SectionPos.blockToSectionCoord(Mth.floor(region.z()));
        chunks.add(ChunkPos.pack(x, z));
    }

    private static void addPlayArea(Set<Long> chunks, PlayArea area) {
        if (area == null) return;
        var bounds = area.bounds();
        int minChunkX = SectionPos.blockToSectionCoord(Mth.floor(bounds.minX()));
        int maxChunkX = SectionPos.blockToSectionCoord(Mth.floor(bounds.maxX()));
        int minChunkZ = SectionPos.blockToSectionCoord(Mth.floor(bounds.minZ()));
        int maxChunkZ = SectionPos.blockToSectionCoord(Mth.floor(bounds.maxZ()));
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                if (chunkIntersects(area, chunkX, chunkZ)) chunks.add(ChunkPos.pack(chunkX, chunkZ));
            }
        }
    }

    static boolean chunkIntersects(PlayArea area, int chunkX, int chunkZ) {
        return area.intersectsChunk(chunkX, chunkZ);
    }
}
