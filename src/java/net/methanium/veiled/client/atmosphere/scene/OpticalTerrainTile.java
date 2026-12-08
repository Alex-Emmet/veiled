package net.methanium.veiled.client.atmosphere.scene;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.BitSet;
import net.methanium.veiled.client.atmosphere.scene.model.BakedCubeFaces;
import net.methanium.veiled.client.atmosphere.scene.model.OpticalModelAtlas;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.scene.OpticalTileChanges.Geometry;
import net.methanium.veiled.client.atmosphere.scene.OpticalTileChanges.LightRevision;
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
import org.lwjgl.opengl.GL45C;

final class OpticalTerrainTile {
    private static final int SIZE = RendererContract.SCENE_TILE_SIZE;
    private static final int CELLS = SIZE * SIZE * SIZE;
    private static final int LIGHT_MASK = 15;
    private static final Direction[] DIRECTIONS = Direction.values();

    record ResidentTile(LevelChunk chunk, LevelChunkSection section, LevelChunk[] halo, int[] models,
            boolean needsModelSlot, int modelRevision, boolean animatedAtlas, boolean inCellTerrain, int modelCandidates,
            int cubeCells, int meshCells) {
        boolean stillCurrent(ClientLevel level, long key) {
            return matchesTerrain(level, SectionPos.x(key), SectionPos.y(key), SectionPos.z(key), section, halo);
        }
    }
    static final class Tile {
        private final ResidentTile resident;
        private final int[] materials, geometryWords;
        private LightProduct publishedLight;

        Tile(ResidentTile resident, int[] materials, int[] geometryWords) {
            this.resident = resident;
            this.materials = materials;
            this.geometryWords = geometryWords;
        }

        ResidentTile resident() { return resident; }

        LightProduct captureLights(Geometry geometry, LightRevision revision) {
            var old = publishedLight;
            boolean freshGeometry = old == null || old.geometry != geometry;
            boolean sampleBlock = freshGeometry || old.revision.block() != revision.block();
            boolean sampleSky = freshGeometry || old.revision.sky() != revision.sky();
            var source = freshGeometry ? geometryWords : old.words;
            var words = source.clone();
            var section = SectionPos.of(geometry.section());
            boolean blockChanged = sampleBlock && refreshLight(words, geometry.level(), section, LightLayer.BLOCK,
                RendererContract.SCENE_BLOCK_LIGHT_SHIFT);
            boolean skyChanged = sampleSky && refreshLight(words, geometry.level(), section, LightLayer.SKY,
                RendererContract.SCENE_SKY_LIGHT_SHIFT);
            return new LightProduct(geometry, revision, words, freshGeometry || blockChanged || skyChanged, skyChanged);
        }

        void uploadMaterials(int texture, int x, int y, int z) {
            GL45C.glTextureSubImage3D(texture, 0, x, y, z, SIZE, SIZE, SIZE,
                GL45C.GL_RG_INTEGER, GL45C.GL_UNSIGNED_INT, materials);
        }

        void publishLight(LightProduct product) {
            publishedLight = product;
        }
    }

    static final class LightProduct {
        private final Geometry geometry;
        private final LightRevision revision;
        private final int[] words;
        private final boolean changed, skyChanged;

        private LightProduct(Geometry geometry, LightRevision revision, int[] words, boolean changed, boolean skyChanged) {
            this.geometry = geometry;
            this.revision = revision;
            this.words = words;
            this.changed = changed;
            this.skyChanged = skyChanged;
        }

        boolean current(ClientLevel level, int epoch, OpticalTileChanges changes) {
            return changes.current(geometry, level, epoch) && revision.equals(changes.lightRevision(geometry.section()));
        }

        LightRevision revision() { return revision; }
        boolean changed() { return changed; }
        boolean skyChanged() { return skyChanged; }

        void upload(int texture, int x, int y, int z) {
            GL45C.glTextureSubImage3D(texture, 0, x, y, z, SIZE, SIZE, SIZE,
                GL45C.GL_RED_INTEGER, GL45C.GL_UNSIGNED_INT, words);
        }
    }

    private static boolean refreshLight(int[] words, ClientLevel level, SectionPos section, LightLayer layer, int shift) {
        var position = new BlockPos.MutableBlockPos();
        boolean changed = false;
        for (int index = 0; index < CELLS; index++) {
            int x = index % SIZE, y = index / SIZE % SIZE, z = index / (SIZE * SIZE);
            int light = level.getBrightness(layer, position.set(
                section.minBlockX() + x, section.minBlockY() + y, section.minBlockZ() + z));
            int updated = replaceLightLevel(words[index], shift, light);
            changed |= updated != words[index];
            words[index] = updated;
        }
        return changed;
    }

    static int replaceLightLevel(int word, int shift, int light) {
        return (word & ~(LIGHT_MASK << shift)) | (light << shift);
    }

    record SeedChanges(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        static SeedChanges include(SeedChanges changes, long key) {
            int x = SectionPos.x(key) * SIZE, y = SectionPos.y(key) * SIZE, z = SectionPos.z(key) * SIZE;
            int maxX = x + SIZE - 1, maxY = y + SIZE - 1, maxZ = z + SIZE - 1;
            return new SeedChanges(x, y, z, maxX, maxY, maxZ).union(changes);
        }

        SeedChanges union(SeedChanges other) {
            if (other == null) return this;

            return new SeedChanges(Math.min(minX, other.minX), Math.min(minY, other.minY), Math.min(minZ, other.minZ),
                Math.max(maxX, other.maxX), Math.max(maxY, other.maxY), Math.max(maxZ, other.maxZ));
        }
    }

    final Geometry geometry;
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
    boolean inCellTerrain = true;

    OpticalTerrainTile(Geometry geometry, int modelRevision) {
        this.geometry = geometry;
        var level = geometry.level();
        long key = geometry.section();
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

    void captureCell(Minecraft client, ClientLevel level, BakedCubeFaces faces,
            Object2IntMap<BlockState> ids, BlockStateModelSet blockModels, int index) {
        int dx = index % SIZE, dy = index / SIZE % SIZE, dz = index / (SIZE * SIZE);
        var state = section.getBlockState(dx, dy, dz);
        position.set(x * SIZE + dx, y * SIZE + dy, z * SIZE + dz);
        int emission = state.getLightEmission();
        int unknown = RendererContract.SCENE_ID_MASK;
        int material = state.isAir() ? 0 : ids == null ? unknown : ids.getOrDefault(state, unknown);
        if (state.getRenderShape() == RenderShape.MODEL) modelCandidates++;
        int modelSlot = faces.index(blockModels, state, position);
        var atlas = faces.atlas();
        needsModelSlot |= modelSlot < 0;
        int cube = Math.max(0, modelSlot);
        int cull = enabledFaces(level, state, atlas.cullFaces(cube));
        if (cull < 0 || !overhangsBuried(level, atlas.overhangFaces(cube))) {
            cube = 0;
            cull = 0;
        }
        if (atlas.isExactCube(cube)) cubeCells++;
        else if (cube != 0) meshCells++;
        if (cube != 0 && !models.get(cube)) {
            models.set(cube);
            atlas.pin(cube);
            animatedAtlas |= atlas.hasAnimatedSprite(cube);
        }
        boolean empty = state.isAir() || state.is(Blocks.LIGHT) && state.getFluidState().isEmpty();
        inCellTerrain &= empty || cube != 0 && atlas.overhangFaces(cube) == 0;
        int tintIndex = atlas.tintIndex(cube);
        var tint = tintIndex < 0 ? null : client.getBlockColors().getTintSource(state, tintIndex);
        materials[2 * index] = (material & RendererContract.SCENE_ID_MASK) | (emission << RendererContract.SCENE_EMISSION_SHIFT);
        materials[2 * index + 1] = tint == null ? -1 : tint.colorInWorld(state, level, position);
        validity[index] = RendererContract.SCENE_PRESENT | (cube << RendererContract.SCENE_CUBE_SHIFT)
            | (empty ? RendererContract.SCENE_EMPTY : 0)
            | cull << RendererContract.SCENE_TERRAIN_CULL_SHIFT
            | OpticalWater.topology(level, position, state, neighbor)
            | atlas.generation(cube) << RendererContract.SCENE_CUBE_GENERATION_SHIFT;
    }

    private int enabledFaces(ClientLevel level, BlockState state, int faces) {
        if (faces == 0) return 0;
        int enabled = 0;
        for (var face : DIRECTIONS) {
            int bit = 1 << face.get3DDataValue();
            if ((faces & bit) == 0) continue;

            var adjacent = adjacentState(level, face);
            if (adjacent == null) return -1;
            if (Block.shouldRenderFace(state, adjacent, face)) enabled |= bit;
        }
        return enabled;
    }

    // Traversal tests a model only in its own cell, so overhangs must stay behind a neighbor's full face.
    private boolean overhangsBuried(ClientLevel level, int faces) {
        for (var face : DIRECTIONS) {
            if ((faces & 1 << face.get3DDataValue()) == 0) continue;
            var adjacent = adjacentState(level, face);
            if (adjacent == null || !adjacent.isFaceSturdy(level, neighbor, face.getOpposite())) return false;
        }
        return true;
    }

    private BlockState adjacentState(ClientLevel level, Direction face) {
        neighbor.setWithOffset(position, face);
        int x = neighbor.getX() >> 4, z = neighbor.getZ() >> 4;
        var adjacent = x == chunk.getPos().x() && z == chunk.getPos().z()
            ? chunk : level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
        return adjacent == null ? null : adjacent.getBlockState(neighbor);
    }

    boolean stillCurrent(ClientLevel level) {
        return matchesTerrain(level, x, y, z, section, halo);
    }

    private static boolean matchesTerrain(ClientLevel level, int x, int y, int z, LevelChunkSection section, LevelChunk[] halo) {
        if (halo[4].getSection(level.getSectionIndexFromSectionY(y)) != section) return false;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (level.getChunkSource().getChunk(x + dx, z + dz, ChunkStatus.FULL, false)
                        != halo[(dz + 1) * 3 + dx + 1]) return false;
            }
        }
        return true;
    }

    void release(OpticalModelAtlas atlas) {
        models.stream().forEach(atlas::release);
    }

    Tile freeze() {
        return new Tile(new ResidentTile(chunk, section, halo, models.stream().toArray(), needsModelSlot, modelRevision,
            animatedAtlas, inCellTerrain, modelCandidates, cubeCells, meshCells), materials, validity);
    }
}
