package net.methanium.veiled.client.atmosphere.scene;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.BitSet;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

final class OpticalTerrainTile {
    private static final int SIZE = RendererContract.SCENE_TILE_SIZE;
    private static final int CELLS = SIZE * SIZE * SIZE;
    private static final Direction[] DIRECTIONS = Direction.values();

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

    void captureCell(Minecraft client, ClientLevel level, BakedCubeFaces faces, Object2IntMap<BlockState> ids,
            BlockStateModelSet blockModels, int index, SceneCaptureBudget budget) {
        int dx = index % SIZE, dy = index / SIZE % SIZE, dz = index / (SIZE * SIZE);
        var state = section.getBlockState(dx, dy, dz);
        position.set(x * SIZE + dx, y * SIZE + dy, z * SIZE + dz);
        int emission = state.getLightEmission();
        int unknown = RendererContract.SCENE_ID_MASK;
        int material = state.isAir() ? 0 : ids == null ? unknown : ids.getOrDefault(state, unknown);
        int cube = 0;
        int cull = 0;
        if (state.getRenderShape() == RenderShape.MODEL) modelCandidates++;
        if (state.getRenderShape() == RenderShape.MODEL
                && state.getFluidState().isEmpty() && !state.hasBlockEntity() && !state.hasOffsetFunction()) {
            var model = blockModels.get(state);
            if (model != blockModels.missingModel()) {
                int modelSlot = faces.index(model, state.getSeed(position), budget);
                needsModelSlot |= modelSlot < 0;
                cube = Math.max(0, modelSlot);
                cull = enabledFaces(level, state, faces.cullFaces(cube));
                if (cull < 0) {
                    cube = 0;
                    cull = 0;
                }
            }
        }
        if (faces.isExactCube(cube)) cubeCells++;
        else if (cube != 0) meshCells++;
        if (cube != 0 && !models.get(cube)) {
            models.set(cube);
            faces.pin(cube);
            animatedAtlas |= faces.hasAnimatedSprite(cube);
        }
        boolean empty = state.isAir() || state.is(Blocks.LIGHT) && state.getFluidState().isEmpty();
        int tintIndex = faces.tintIndex(cube);
        var tint = tintIndex < 0 ? null : client.getBlockColors().getTintSource(state, tintIndex);
        materials[2 * index] = (material & RendererContract.SCENE_ID_MASK) | (emission << RendererContract.SCENE_EMISSION_SHIFT);
        materials[2 * index + 1] = tint == null ? -1 : tint.colorInWorld(state, level, position);
        validity[index] = RendererContract.SCENE_PRESENT | (cube << RendererContract.SCENE_CUBE_SHIFT)
            | (empty ? RendererContract.SCENE_EMPTY : 0)
            | cull << RendererContract.SCENE_TERRAIN_CULL_SHIFT
            | OpticalWater.flatHeight(level, position, state, neighbor) << RendererContract.SCENE_WATER_HEIGHT_SHIFT
            | level.getBrightness(LightLayer.BLOCK, position) << RendererContract.SCENE_BLOCK_LIGHT_SHIFT
            | level.getBrightness(LightLayer.SKY, position) << RendererContract.SCENE_SKY_LIGHT_SHIFT
            | faces.generation(cube) << RendererContract.SCENE_CUBE_GENERATION_SHIFT;
    }

    private int enabledFaces(ClientLevel level, BlockState state, int faces) {
        if (faces == 0) return 0;
        int enabled = 0;
        for (var face : DIRECTIONS) {
            int bit = 1 << face.get3DDataValue();
            if ((faces & bit) == 0) continue;

            neighbor.setWithOffset(position, face);
            int x = neighbor.getX() >> 4, z = neighbor.getZ() >> 4;
            var adjacent = x == chunk.getPos().x() && z == chunk.getPos().z()
                ? chunk : level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
            if (adjacent == null) return -1;
            if (Block.shouldRenderFace(state, adjacent.getBlockState(neighbor), face)) enabled |= bit;
        }
        return enabled;
    }

    void release(BakedCubeFaces faces) {
        models.stream().forEach(faces::release);
    }

    Tile freeze() {
        return new Tile(new ResidentTile(chunk, models.stream().toArray(), needsModelSlot, modelRevision,
            animatedAtlas, modelCandidates, cubeCells, meshCells), materials, validity);
    }
}
