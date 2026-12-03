package net.methanium.veiled.client.atmosphere.scene;

import java.util.BitSet;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

final class OpticalTerrainTile {
    private static final int SIZE = RendererContract.SCENE_TILE_SIZE;
    private static final int CELLS = SIZE * SIZE * SIZE;

    record ResidentTile(LevelChunk chunk, int[] models, boolean needsModelSlot, int modelRevision,
            boolean animatedAtlas, int modelCandidates, int cubeCells, int meshCells) {}
    record Tile(ResidentTile resident, int[] materials, int[] validity) {}

    final int x, y, z, modelRevision;
    final LevelChunk chunk;
    final LevelChunkSection section;
    final LevelChunk[] halo = new LevelChunk[9];
    final int[] materials = new int[2 * CELLS], validity = new int[CELLS];
    final BitSet models = new BitSet();
    final BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
    final BlockPos.MutableBlockPos neighbor = new BlockPos.MutableBlockPos();
    int cursor, modelCandidates, cubeCells, meshCells;
    boolean needsModelSlot, animatedAtlas;

    OpticalTerrainTile(ClientLevel level, long key, int modelRevision) {
        x = SectionPos.x(key);
        y = SectionPos.y(key);
        z = SectionPos.z(key);
        this.modelRevision = modelRevision;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                halo[(dz + 1) * 3 + dx + 1] = level.getChunkSource().getChunk(x + dx, z + dz, ChunkStatus.FULL, false);
            }
        }
        chunk = halo[4];
        section = chunk.getSection(level.getSectionIndexFromSectionY(y));
    }

    boolean stillCurrent(ClientLevel level) {
        if (chunk.getSection(level.getSectionIndexFromSectionY(y)) != section) return false;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (level.getChunkSource().getChunk(x + dx, z + dz, ChunkStatus.FULL, false)
                        != halo[(dz + 1) * 3 + dx + 1]) return false;
            }
        }
        return true;
    }

    void release(BakedCubeFaces faces) {
        models.stream().forEach(faces::release);
    }

    Tile freeze() {
        return new Tile(new ResidentTile(chunk, models.stream().toArray(), needsModelSlot, modelRevision,
            animatedAtlas, modelCandidates, cubeCells, meshCells), materials, validity);
    }
}
