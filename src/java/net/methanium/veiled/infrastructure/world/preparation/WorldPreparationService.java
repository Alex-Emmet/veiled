package net.methanium.veiled.infrastructure.world.preparation;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntConsumer;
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
    private final int maxOutstanding;
    public WorldPreparationService() { this(8); }
    public WorldPreparationService(int maxOutstanding) {
        if (maxOutstanding <= 0 || maxOutstanding > 1024) throw new IllegalArgumentException("Invalid outstanding chunk limit");
        this.maxOutstanding = maxOutstanding;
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
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Chunk preparation requires server thread");
        Set<Long> added = new HashSet<>();
        var completed = new java.util.concurrent.atomic.AtomicInteger();
        var lease = new PreparedChunkLease(level, added, PREPARATION_TICKET_RADIUS, packed -> releaseTicket(level, packed));
        var result = new CompletableFuture<PreparedChunkLease>();
        long started = System.nanoTime();
        var queue = new ChunkLoadQueue(requiredChunks, maxOutstanding,
            task -> level.getServer().schedule(new net.minecraft.server.TickTask(level.getServer().getTickCount(), task)),
            packed -> {
                ticketOwners.computeIfAbsent(level, ignored -> new java.util.HashMap<>()).merge(packed, 1, Integer::sum);
                added.add(packed);
            }, packed -> {
                ChunkPos pos = new ChunkPos(ChunkPos.getX(packed), ChunkPos.getZ(packed));
                return request.apply(pos).thenAccept(chunkResult -> {
                    if (chunkResult instanceof ChunkResult<?> chunk && !chunk.isSuccess()) {
                        throw new IllegalStateException("Could not prepare map chunk " + pos + ": " + chunk.getError());
                    }
                });
            }, completed::incrementAndGet, onChunkReady, outstandingChanged);
        queue.future().whenComplete((ignored, failure) -> {
            outstandingChanged.accept(0);
            net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
                net.methanium.veiled.debug.performance.PerformanceStage.CHUNK_PREPARE, System.nanoTime() - started);
            if (failure != null) {
                try { lease.release(); }
                catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
                result.completeExceptionally(failure);
            } else result.complete(lease);
        });
        result.whenCompleteAsync((ignored, failure) -> {
            if (failure != null) { queue.cancel(); lease.release(); }
        }, level.getServer());
        queue.pump();
        return new ChunkPreparationHandle(requiredChunks.size(), completed, lease, result, queue::cancel);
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
        }
        if (owners.isEmpty()) ticketOwners.remove(level);
    }

    public ChunkPreparationHandle prepareAcousticAreaAsync(ServerLevel level, MapDefinition map) {
        return loadChunks(level, matchChunks(map));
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

        return new LobbyChunkPlan(validation, residency, () -> {
            Set<Long> background = new HashSet<>();
            addPlayArea(background, map.playArea());
            return background;
        });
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
            () -> loadChunks(level, plan.background().stream().sorted().toList(), request, ignored -> {}, outstanding), started);
    }

    public ChunkPreparationHandle prepareMatch(ServerLevel level, MapDefinition map) {
        return loadChunks(level, planMatchChunks(map).ordered(), pos -> level.getChunkSource().addTicketAndLoadWithRadius(
            preparationTicket, pos, PREPARATION_TICKET_RADIUS));
    }

    public MatchChunkPreparation prepareMatchStaged(ServerLevel level, MapDefinition map) {
        return prepareMatchStaged(level, planMatchChunks(map), pos -> level.getChunkSource().addTicketAndLoadWithRadius(
            preparationTicket, pos, PREPARATION_TICKET_RADIUS));
    }
    MatchChunkPreparation prepareMatchStaged(ServerLevel level, MatchChunkPlan plan,
            java.util.function.Function<ChunkPos, CompletableFuture<?>> request) {
        long started = System.nanoTime();
        var tracker = new ChunkReadinessTracker(plan);
        tracker.readiness().initialReady().whenComplete((ignored, failure) -> net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
            net.methanium.veiled.debug.performance.PerformanceStage.CHUNK_INITIAL_READINESS, System.nanoTime() - started));
        tracker.readiness().phaseReady().whenComplete((ignored, failure) -> net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
            net.methanium.veiled.debug.performance.PerformanceStage.CHUNK_PHASE_READINESS, System.nanoTime() - started));
        tracker.readiness().allReady().whenComplete((ignored, failure) -> net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
            net.methanium.veiled.debug.performance.PerformanceStage.CHUNK_BACKGROUND_PREPARE, System.nanoTime() - started));
        var handle = loadChunks(level, plan.ordered(), request, tracker::completed);
        handle.future().whenComplete((ignored, failure) -> { if (failure != null) tracker.fail(failure); });
        return new MatchChunkPreparation(tracker.readiness(), handle);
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
        Set<Long> background = new HashSet<>(matchChunks(map));
        background.removeAll(initial); background.removeAll(phase);
        return new MatchChunkPlan(initial, phase, background);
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
