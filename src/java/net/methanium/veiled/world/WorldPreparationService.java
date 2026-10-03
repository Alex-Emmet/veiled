package net.methanium.veiled.world;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.CircularPlayArea;
import net.methanium.veiled.map.PositionRegion;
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
    private static final int PREPARATION_TICKET_RADIUS = 2;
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

    public CompletableFuture<PreparedChunkLease> prepareNewEditorAsync(ServerLevel level, PositionRegion origin) {
        if (origin == null) origin = new PositionRegion(0.5, 64, 0.5, 0, 0, 1.5);
        return loadChunks(level, Set.of(ChunkPos.pack(
            SectionPos.blockToSectionCoord(Mth.floor(origin.x())),
            SectionPos.blockToSectionCoord(Mth.floor(origin.z())))));
    }

    private CompletableFuture<PreparedChunkLease> loadChunks(ServerLevel level, Set<Long> chunks) {
        Set<Long> added = new HashSet<>();
        java.util.List<CompletableFuture<?>> loads = new java.util.ArrayList<>();
        try {
            for (long packed : chunks) {
                ChunkPos pos = new ChunkPos(ChunkPos.getX(packed), ChunkPos.getZ(packed));
                var loading = level.getChunkSource().addTicketAndLoadWithRadius(
                    TicketType.PLAYER_LOADING, pos, PREPARATION_TICKET_RADIUS);
                added.add(packed);
                loads.add(loading
                .thenAccept(result -> {
                    if (result instanceof ChunkResult<?> chunk && !chunk.isSuccess()) {
                        throw new IllegalStateException("Could not prepare map chunk " + pos + ": " + chunk.getError());
                    }
                }));
            }
        } catch (RuntimeException failure) {
            new PreparedChunkLease(level, added, PREPARATION_TICKET_RADIUS).release();
            throw failure;
        }
        PreparedChunkLease lease = new PreparedChunkLease(level, added, PREPARATION_TICKET_RADIUS);
        return CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new))
            .handleAsync((ignored, failure) -> {
                if (failure != null) {
                    lease.release();
                    throw new java.util.concurrent.CompletionException(failure);
                }
                return lease;
            }, level.getServer());
    }

    public CompletableFuture<PreparedChunkLease> prepareMatchAsync(ServerLevel level, MapDefinition map) {
        return loadChunks(level, matchChunks(map));
    }

    public CompletableFuture<PreparedChunkLease> preparePreviewAsync(ServerLevel level, MapDefinition map) {
        return prepareNewEditorAsync(level, map.daySpawn());
    }

    Set<Long> matchChunks(MapDefinition map) {
        Set<Long> chunks = new HashSet<>();
        addPlayArea(chunks, map.playArea());
        add(chunks, map.daySpawn());
        for (var slot : map.playerSlots()) {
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

    private static void addPlayArea(Set<Long> chunks, CircularPlayArea area) {
        if (area == null) return;
        int minChunkX = SectionPos.blockToSectionCoord(Mth.floor(area.centerX() - area.radius()));
        int maxChunkX = SectionPos.blockToSectionCoord(Mth.floor(area.centerX() + area.radius()));
        int minChunkZ = SectionPos.blockToSectionCoord(Mth.floor(area.centerZ() - area.radius()));
        int maxChunkZ = SectionPos.blockToSectionCoord(Mth.floor(area.centerZ() + area.radius()));
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                chunks.add(ChunkPos.pack(chunkX, chunkZ));
            }
        }
    }
}
