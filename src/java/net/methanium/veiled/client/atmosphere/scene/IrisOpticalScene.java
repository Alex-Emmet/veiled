package net.methanium.veiled.client.atmosphere.scene;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.BitSet;
import java.util.Set;
import net.irisshaders.iris.gl.image.GlImage;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.uniforms.CameraUniforms;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.joml.Vector2f;
import org.lwjgl.opengl.GL45C;

public final class IrisOpticalScene {
    private static final int SIZE = RendererContract.SCENE_TILE_SIZE;
    private static final int TILE_BUDGET = 2;
    private static final int[] EMPTY_TILE = new int[SIZE * SIZE * SIZE];
    private static final int FACE_WIDTH = RendererContract.SCENE_TERRAIN_WIDTH;
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final int[] UNPACK_FIELDS = {GL45C.GL_UNPACK_ALIGNMENT, GL45C.GL_UNPACK_ROW_LENGTH,
        GL45C.GL_UNPACK_IMAGE_HEIGHT, GL45C.GL_UNPACK_SKIP_ROWS, GL45C.GL_UNPACK_SKIP_PIXELS,
        GL45C.GL_UNPACK_SKIP_IMAGES, GL45C.GL_UNPACK_SWAP_BYTES};
    private static IrisOpticalScene current;

    private final GlImage baseline, validity, atlasFaces;
    private final SceneActorMeshes actors;
    private final int extent, textureSize;
    private final BakedCubeFaces faces = new BakedCubeFaces();
    private final Long2ObjectOpenHashMap<ResidentTile> tiles = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<Tile> dirtySlots = new Long2ObjectOpenHashMap<>();
    private final LongArrayList missing = new LongArrayList();
    private ClientLevel level;
    private int opticalEpoch;
    private boolean reset, ready, failed, animatedAtlas;
    private int historyGeneration;

    private record ResidentTile(LevelChunk chunk, int[] models, boolean needsModelSlot, int modelRevision, boolean animatedAtlas) {}
    private record Tile(ResidentTile resident, int[] materials, int[] validity) {}

    public IrisOpticalScene(Set<GlImage> images, int extent, boolean useActorSamplers) {
        baseline = find(images, "veiledOpticalBaseline");
        validity = find(images, "veiledOpticalValidity");
        atlasFaces = find(images, "veiledSceneCubeFaces");
        this.extent = extent;
        textureSize = extent + SIZE;
        failed = !matches(baseline, textureSize, textureSize, textureSize, GL45C.GL_RG32UI)
            || !matches(validity, textureSize, textureSize, textureSize, GL45C.GL_R32UI)
            || !matches(atlasFaces, FACE_WIDTH, RendererContract.SCENE_CUBE_CAPACITY, 0, GL45C.GL_RGBA32UI);
        actors = failed || !useActorSamplers ? null : SceneActorMeshes.allocate();
        if (failed) LogUtils.getLogger().warn("Veiled direct lighting will use the lightmap because its optical textures are unavailable");
    }

    public void publish() {
        current = this;
        ready = false;
        var camera = ClientTemporalFrame.currentCamera();
        if (failed || camera == null || !ClientTemporalFrame.current().interactive()) return;
        var client = Minecraft.getInstance();
        if (client.level == null) return;
        try {
            update(client, camera);
        } catch (RuntimeException failure) {
            failed = true;
            LogUtils.getLogger().warn("Unable to publish Veiled's optical volume", failure);
        }
    }

    private void update(Minecraft client, CameraRenderState camera) {
        int nextEpoch = ClientShaderHistory.opticalEpoch();
        if (level != client.level || opticalEpoch != nextEpoch) {
            level = client.level;
            opticalEpoch = nextEpoch;
            tiles.clear();
            dirtySlots.clear();
            faces.reset();
            if (actors != null) actors.resetTextures();
            reset = true;
        }
        var center = CameraUniforms.getCameraPositionInt(CameraUniforms.getUnshiftedCameraPosition());
        int originX = center.x - extent / 2, originY = center.y - extent / 2, originZ = center.z - extent / 2;
        int minX = originX >> 4, maxX = (originX + extent - 1) >> 4;
        int minY = Math.max(originY >> 4, level.getMinSectionY());
        int maxY = Math.min((originY + extent - 1) >> 4, level.getMaxSectionY());
        int minZ = originZ >> 4, maxZ = (originZ + extent - 1) >> 4;

        missing.clear();
        for (var it = tiles.keySet().iterator(); it.hasNext();) {
            long key = it.nextLong();
            if (SectionPos.x(key) < minX || SectionPos.x(key) > maxX || SectionPos.y(key) < minY
                    || SectionPos.y(key) > maxY || SectionPos.z(key) < minZ || SectionPos.z(key) > maxZ) {
                release(tiles.get(key));
                dirtySlots.put(textureSlot(key), null);
                it.remove();
            }
        }
        int modelRevision = faces.publishCompleted();
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
                for (int y = minY; y <= maxY; y++) {
                    long key = SectionPos.asLong(x, y, z);
                    var old = tiles.get(key);
                    if (old != null && old.chunk() == chunk) {
                        if (old.needsModelSlot() && old.modelRevision() != modelRevision) missing.add(key);
                        continue;
                    }
                    if (old != null) retire(key);
                    if (chunk != null) missing.add(key);
                }
            }
        }

        missing.sort((long first, long second) -> Integer.compare(
            distanceSquared(first, center.x, center.y, center.z),
            distanceSquared(second, center.x, center.y, center.z)));
        for (int i = 0; i < Math.min(TILE_BUDGET, missing.size()); i++) {
            long key = missing.getLong(i);
            int x = SectionPos.x(key), z = SectionPos.z(key);
            var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
            retire(key);
            var tile = capture(client, chunk, x, SectionPos.y(key), z, modelRevision);
            tiles.put(key, tile.resident());
            dirtySlots.put(textureSlot(key), tile);
        }

        if (actors != null) actors.capture(client, camera, extent);
        boolean terrainChanged = reset || !dirtySlots.isEmpty();
        if (terrainChanged || actors != null) {
            upload();
            dirtySlots.clear();
            reset = false;
            if (terrainChanged) {
                historyGeneration++;
                animatedAtlas = tiles.values().stream().anyMatch(ResidentTile::animatedAtlas);
            }
        }
        ready = !tiles.isEmpty();
    }

    private Tile capture(Minecraft client, LevelChunk chunk, int x, int y, int z, int modelRevision) {
        var ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();
        var models = client.getModelManager().getBlockStateModelSet();
        var section = chunk.getSection(level.getSectionIndexFromSectionY(y));
        int[] materials = new int[2 * EMPTY_TILE.length], known = new int[EMPTY_TILE.length];
        var referencedModels = new BitSet();
        boolean needsModelSlot = false;
        boolean usesAnimatedAtlas = false;
        var position = new BlockPos.MutableBlockPos();
        var neighbor = new BlockPos.MutableBlockPos();
        for (int dz = 0; dz < SIZE; dz++) {
            for (int dy = 0; dy < SIZE; dy++) {
                for (int dx = 0; dx < SIZE; dx++) {
                    int index = (dz * SIZE + dy) * SIZE + dx;
                    var state = section.getBlockState(dx, dy, dz);
                    position.set(x * SIZE + dx, y * SIZE + dy, z * SIZE + dz);
                    int emission = state.getLightEmission();
                    int unknown = RendererContract.SCENE_ID_MASK;
                    int material = state.isAir() ? 0 : ids == null ? unknown : ids.getOrDefault(state, unknown);
                    int cube = 0;
                    int cull = 0;
                    if (state.getRenderShape() == RenderShape.MODEL
                            && state.getFluidState().isEmpty() && !state.hasBlockEntity() && !state.hasOffsetFunction()) {
                        var model = models.get(state);
                        if (model != models.missingModel()) {
                            int modelSlot = faces.index(model, state.getSeed(position));
                            needsModelSlot |= modelSlot < 0;
                            cube = Math.max(0, modelSlot);
                            cull = enabledFaces(state, position, neighbor, chunk, faces.cullFaces(cube));
                            if (cull < 0) {
                                cube = 0;
                                cull = 0;
                            }
                        }
                    }
                    if (cube != 0 && !referencedModels.get(cube)) {
                        referencedModels.set(cube);
                        faces.pin(cube);
                        usesAnimatedAtlas |= faces.hasAnimatedSprite(cube);
                    }
                    boolean empty = state.isAir() || state.is(Blocks.LIGHT) && state.getFluidState().isEmpty();
                    int tintIndex = faces.tintIndex(cube);
                    var tint = tintIndex < 0 ? null : client.getBlockColors().getTintSource(state, tintIndex);
                    materials[2 * index] = (material & RendererContract.SCENE_ID_MASK) | (emission << RendererContract.SCENE_EMISSION_SHIFT);
                    materials[2 * index + 1] = tint == null ? -1 : tint.colorInWorld(state, level, position);
                    known[index] = RendererContract.SCENE_PRESENT | (cube << RendererContract.SCENE_CUBE_SHIFT)
                        | (empty ? RendererContract.SCENE_EMPTY : 0)
                        | cull << RendererContract.SCENE_TERRAIN_CULL_SHIFT
                        | OpticalWater.flatHeight(level, position, state, neighbor) << RendererContract.SCENE_WATER_HEIGHT_SHIFT
                        | level.getBrightness(LightLayer.BLOCK, position) << RendererContract.SCENE_BLOCK_LIGHT_SHIFT
                        | level.getBrightness(LightLayer.SKY, position) << RendererContract.SCENE_SKY_LIGHT_SHIFT
                        | faces.generation(cube) << RendererContract.SCENE_CUBE_GENERATION_SHIFT;
                }
            }
        }
        return new Tile(new ResidentTile(chunk, referencedModels.stream().toArray(), needsModelSlot, modelRevision, usesAnimatedAtlas), materials, known);
    }

    private int enabledFaces(BlockState state, BlockPos position, BlockPos.MutableBlockPos neighbor, LevelChunk chunk, int faces) {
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

    private static int distanceSquared(long section, int x, int y, int z) {
        int dx = SectionPos.x(section) * SIZE + SIZE / 2 - x;
        int dy = SectionPos.y(section) * SIZE + SIZE / 2 - y;
        int dz = SectionPos.z(section) * SIZE + SIZE / 2 - z;
        return dx * dx + dy * dy + dz * dz;
    }

    private long textureSlot(long key) {
        return SectionPos.asLong(Math.floorMod(SectionPos.x(key) * SIZE, textureSize),
            Math.floorMod(SectionPos.y(key) * SIZE, textureSize),
            Math.floorMod(SectionPos.z(key) * SIZE, textureSize));
    }

    private void retire(long key) {
        var tile = tiles.remove(key);
        if (tile != null) {
            release(tile);
            dirtySlots.put(textureSlot(key), null);
        }
    }

    private void release(ResidentTile tile) {
        for (int model : tile.models()) faces.release(model);
    }

    private void upload() {
        int[] previousFields = new int[UNPACK_FIELDS.length];
        int previousUnpackBuffer = GL45C.glGetInteger(GL45C.GL_PIXEL_UNPACK_BUFFER_BINDING);
        GL45C.glBindBuffer(GL45C.GL_PIXEL_UNPACK_BUFFER, 0);
        for (int i = 0; i < UNPACK_FIELDS.length; i++) {
            previousFields[i] = GL45C.glGetInteger(UNPACK_FIELDS[i]);
            GL45C.glPixelStorei(UNPACK_FIELDS[i], i == 0 ? 4 : 0);
        }
        try {
            if (actors != null) actors.upload();
            if (reset) GL45C.glClearTexImage(validity.getId(), 0, GL45C.GL_RED_INTEGER, GL45C.GL_UNSIGNED_INT, (int[]) null);
            for (var entry : dirtySlots.long2ObjectEntrySet()) {
                long key = entry.getLongKey();
                int x = SectionPos.x(key), y = SectionPos.y(key), z = SectionPos.z(key);
                var tile = entry.getValue();
                if (tile != null) {
                    GL45C.glTextureSubImage3D(baseline.getId(), 0, x, y, z, SIZE, SIZE, SIZE,
                        GL45C.GL_RG_INTEGER, GL45C.GL_UNSIGNED_INT, tile.materials());
                }
                GL45C.glTextureSubImage3D(validity.getId(), 0, x, y, z, SIZE, SIZE, SIZE,
                    GL45C.GL_RED_INTEGER, GL45C.GL_UNSIGNED_INT, tile == null ? EMPTY_TILE : tile.validity());
            }
            faces.upload(atlasFaces.getId());
        } finally {
            for (int i = 0; i < UNPACK_FIELDS.length; i++)
                GL45C.glPixelStorei(UNPACK_FIELDS[i], previousFields[i]);
            GL45C.glBindBuffer(GL45C.GL_PIXEL_UNPACK_BUFFER, previousUnpackBuffer);
        }
    }

    public void close() {
        if (current == this) current = null;
        if (actors != null) actors.close();
        faces.close();
        tiles.clear();
        dirtySlots.clear();
    }

    public static void invalidateCell(ClientLevel level, BlockPos pos) {
        if (current == null || current.level != level) return;
        for (int z = (pos.getZ() - 1) >> 4; z <= (pos.getZ() + 1) >> 4; z++) {
            for (int y = (pos.getY() - 1) >> 4; y <= (pos.getY() + 1) >> 4; y++) {
                for (int x = (pos.getX() - 1) >> 4; x <= (pos.getX() + 1) >> 4; x++) {
                    current.retire(SectionPos.asLong(x, y, z));
                }
            }
        }
    }

    public static void invalidateSection(ClientLevel level, long section) {
        if (current != null && current.level == level) current.retire(section);
    }

    public static void invalidateChunk(ClientLevel level, int x, int z) {
        if (current == null || current.level != level) return;
        for (var it = current.tiles.keySet().iterator(); it.hasNext();) {
            long key = it.nextLong();
            if (Math.abs(SectionPos.x(key) - x) <= 1 && Math.abs(SectionPos.z(key) - z) <= 1) {
                current.release(current.tiles.get(key));
                current.dirtySlots.put(current.textureSlot(key), null);
                it.remove();
            }
        }
    }

    public static boolean ready() {
        return current != null && current.ready && ClientTemporalFrame.current().interactive();
    }

    public static boolean usesAnimatedAtlas() {
        return ready() && current.animatedAtlas;
    }

    public static boolean traceable() {
        return ready() && current.actors != null;
    }

    public int actorMeshTexture() { return actors == null ? 0 : actors.mesh(); }

    public int actorAtlasTexture() { return actors == null ? 0 : actors.atlas(); }

    public static int historyGeneration() {
        return ready() ? current.historyGeneration : 0;
    }

    public static Vector2f worldHeightRange() {
        var level = Minecraft.getInstance().level;
        return level == null ? new Vector2f() : new Vector2f(level.getMinY(), level.getMaxY());
    }

    private static GlImage find(Set<GlImage> images, String name) {
        return images.stream().filter(image -> image.getName().equals(name)).findFirst().orElse(null);
    }

    private static boolean matches(GlImage image, int width, int height, int depth, int format) {
        if (image == null) return false;
        int texture = image.getId();
        return GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_INTERNAL_FORMAT) == format
            && GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_WIDTH) == width
            && GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_HEIGHT) == height
            && (depth == 0 || GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_DEPTH) == depth);
    }
}
