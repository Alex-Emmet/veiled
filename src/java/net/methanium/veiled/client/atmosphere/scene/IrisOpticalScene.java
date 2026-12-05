package net.methanium.veiled.client.atmosphere.scene;

import com.google.common.hash.Hashing;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.Set;
import net.irisshaders.iris.gl.image.GlImage;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.uniforms.CameraUniforms;
import net.methanium.veiled.client.atmosphere.ClientLanternFrame;
import net.methanium.veiled.client.atmosphere.LanternSourceTexture;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.ShaderGpuTimings;
import net.methanium.veiled.client.atmosphere.reflection.ReflectionControlAtlas;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.ResidentTile;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.Tile;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ReactiveRegion;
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
import org.joml.Vector3i;
import org.lwjgl.opengl.GL45C;

public final class IrisOpticalScene {
    private static final int SIZE = RendererContract.SCENE_TILE_SIZE;
    private static final int MAX_PENDING_TILES = 2;
    private static final int CELL_BUDGET = Math.clamp(Integer.getInteger("veiled.shader.captureCells", 2048), 1, 8192);
    private static final long CAPTURE_NANOS = 2_000_000;
    private static final long TILE_BYTES = (long) SIZE * SIZE * SIZE * Integer.BYTES;
    private static final int[] EMPTY_TILE = new int[SIZE * SIZE * SIZE];
    private static final int FACE_WIDTH = RendererContract.SCENE_TERRAIN_WIDTH;
    private static final Direction[] DIRECTIONS = Direction.values();
    private static IrisOpticalScene current;

    private final GlImage baseline, validity, atlasFaces;
    private final SceneActorMeshes actors;
    private final LanternSourceTexture lanterns;
    private final OpticalCaptureViews captures;
    private final int extent, textureSize;
    private final BakedCubeFaces faces = new BakedCubeFaces();
    private final Long2ObjectOpenHashMap<ResidentTile> tiles = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<OpticalTerrainTile> pending = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<Tile> dirtySlots = new Long2ObjectOpenHashMap<>();
    // Superseded tiles keep their rows leased until the upload replacing or clearing their slot is issued.
    private final Long2ObjectOpenHashMap<java.util.List<ResidentTile>> superseded = new Long2ObjectOpenHashMap<>();
    private final LongArrayList missing = new LongArrayList();
    private final Thread owner = Thread.currentThread();
    private ClientLevel level;
    private int opticalEpoch;
    private boolean reset, ready, failed, animatedAtlas;
    private int historyGeneration;
    private int reflectionSceneSerial;
    private int reflectionOpticalGeneration;
    private long reflectionActorEpoch;
    private long terrainGeneration;
    private BlockPos terrainAnchor;
    private boolean terrainCovered;
    private long captureOverruns;
    private long terrainNanos, uploadNanos, lanternNanos;
    private boolean actorReady, transferDeferred;
    private ReactiveRegion lanternDomain;
    private SeedChanges pendingSeedChanges, publishedSeedChanges;

    private record SeedChanges(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        SeedChanges include(int x, int y, int z) {
            return new SeedChanges(Math.min(minX, x), Math.min(minY, y), Math.min(minZ, z),
                Math.max(maxX, x + SIZE - 1), Math.max(maxY, y + SIZE - 1), Math.max(maxZ, z + SIZE - 1));
        }
    }

    public record TerrainSnapshot(IrisOpticalScene owner, int epoch, long generation, BlockPos anchor,
            boolean covered, boolean animatedAtlas) {}

    public IrisOpticalScene(Set<GlImage> images, int extent, boolean useActorSamplers) {
        baseline = find(images, "veiledOpticalBaseline");
        validity = find(images, "veiledOpticalValidity");
        atlasFaces = find(images, "veiledSceneCubeFaces");
        this.extent = extent;
        textureSize = extent + SIZE;
        failed = !matches(baseline, textureSize, textureSize, textureSize, GL45C.GL_RG32UI)
            || !matches(validity, textureSize, textureSize, textureSize, GL45C.GL_R32UI)
            || !matches(atlasFaces, FACE_WIDTH, RendererContract.SCENE_CUBE_CAPACITY, 0, GL45C.GL_RGBA32UI)
            || !matches(find(images, "veiledLightSources"), RendererContract.LPV_LIGHT_SOURCE_ROW_WIDTH,
                RendererContract.lightSourceRows(extent), 0, GL45C.GL_R32UI);
        actors = failed || !useActorSamplers ? null : SceneActorMeshes.allocate();
        lanterns = failed ? null : LanternSourceTexture.allocate();
        captures = new OpticalCaptureViews(extent, actors != null, lanterns != null);
        if (failed) LogUtils.getLogger().warn("Veiled direct lighting will use the lightmap because its optical textures are unavailable");
    }

    public void publish() {
        checkOwner();
        var view = ClientRenderView.current();
        if (view == null) return;
        if (!view.primary()) {
            try {
                if (!failed) captures.bind(this, view);
            } catch (RuntimeException failure) {
                LogUtils.getLogger().warn("Veiled capture will render with baseline lighting", failure);
            }
            return;
        }
        current = this;
        ready = false;
        publishedSeedChanges = null;
        var camera = ClientTemporalFrame.currentCamera();
        var client = Minecraft.getInstance();
        if (failed || camera == null || !ClientTemporalFrame.current().interactive() || client.level == null) {
            if (ClientLanternFrame.clear()) historyGeneration++;
            if (camera != null && ClientTemporalFrame.current().interactive()) updateLanternDomain(null, false);
            return;
        }
        try {
            update(client, camera);
            long actorEpoch = actors == null ? 0 : actors.journalEpoch();
            if (ready && (reflectionOpticalGeneration != historyGeneration || reflectionActorEpoch != actorEpoch)) {
                if (reflectionSceneSerial == RendererContract.REFLECTION_EXACT_INTEGER) {
                    ClientShaderHistory.invalidate();
                    reflectionSceneSerial = 0;
                } else {
                    reflectionSceneSerial++;
                }
                reflectionOpticalGeneration = historyGeneration;
                reflectionActorEpoch = actorEpoch;
            }
        } catch (RuntimeException failure) {
            updateLanternDomain(null, ClientLanternFrame.clear());
            clearPending();
            failed = true;
            LogUtils.getLogger().warn("Unable to publish Veiled's optical volume", failure);
        }
    }

    TerrainSnapshot captureSnapshot(ClientLevel viewLevel, BlockPos anchor) {
        if (!ready || !dirtySlots.isEmpty() || !expectsTerrainAt(viewLevel, anchor)) return null;
        return new TerrainSnapshot(this, opticalEpoch, terrainGeneration, anchor, terrainCovered, animatedAtlas);
    }

    boolean expectsTerrainAt(ClientLevel viewLevel, BlockPos anchor) {
        return level == viewLevel && opticalEpoch == ClientShaderHistory.opticalEpoch() && anchor.equals(terrainAnchor);
    }

    private void update(Minecraft client, CameraRenderState camera) {
        var budget = SceneCaptureBudget.forPublication();
        actorReady = transferDeferred = false;
        terrainNanos = uploadNanos = lanternNanos = 0;
        long start = System.nanoTime();
        int nextEpoch = ClientShaderHistory.opticalEpoch();
        if (level != client.level || opticalEpoch != nextEpoch) {
            level = client.level;
            opticalEpoch = nextEpoch;
            clearPending();
            tiles.clear();
            dirtySlots.clear();
            superseded.clear();
            pendingSeedChanges = null;
            faces.reset();
            if (actors != null) actors.reset();
            reset = true;
        }
        var center = CameraUniforms.getCameraPositionInt(CameraUniforms.getUnshiftedCameraPosition());
        int originX = center.x - extent / 2, originY = center.y - extent / 2, originZ = center.z - extent / 2;
        int minX = originX >> 4, maxX = (originX + extent - 1) >> 4;
        int minY = Math.max(originY >> 4, level.getMinSectionY());
        int maxY = Math.min((originY + extent - 1) >> 4, level.getMaxSectionY());
        int minZ = originZ >> 4, maxZ = (originZ + extent - 1) >> 4;

        missing.clear();
        for (var it = pending.long2ObjectEntrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            var tile = entry.getValue();
            if (tile.x < minX || tile.x > maxX || tile.y < minY || tile.y > maxY || tile.z < minZ || tile.z > maxZ
                    || !tile.stillCurrent(level)) {
                tile.release(faces);
                it.remove();
            }
        }
        for (var it = tiles.keySet().iterator(); it.hasNext();) {
            long key = it.nextLong();
            if (SectionPos.x(key) < minX || SectionPos.x(key) > maxX || SectionPos.y(key) < minY
                    || SectionPos.y(key) > maxY || SectionPos.z(key) < minZ || SectionPos.z(key) > maxZ) {
                queueTileUpdate(key, null, tiles.get(key));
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

        missing.sort((long first, long second) -> {
            int partial = Boolean.compare(pending.containsKey(second), pending.containsKey(first));
            return partial != 0 ? partial : Integer.compare(distanceSquared(first, center.x, center.y, center.z),
                distanceSquared(second, center.x, center.y, center.z));
        });
        advanceCaptures(client, modelRevision, budget);
        terrainNanos = System.nanoTime() - start;

        if (actors != null && !actors.capture(client, camera, extent, opticalEpoch, budget)) {
            updateLanternDomain(null, ClientLanternFrame.clear());
            ClientShaderHistory.invalidateOpticalScene();
            return;
        }
        boolean terrainChanged = reset || !dirtySlots.isEmpty();
        if (terrainChanged || actors != null) {
            start = System.nanoTime();
            transferDeferred = !upload(budget);
            uploadNanos = System.nanoTime() - start;
            if (!transferDeferred) {
                publishedSeedChanges = pendingSeedChanges;
                pendingSeedChanges = null;
            }
            if (terrainChanged) {
                historyGeneration++;
                terrainGeneration++;
                animatedAtlas = tiles.values().stream().anyMatch(ResidentTile::animatedAtlas);
            }
        }
        ready = !transferDeferred && !tiles.isEmpty();
        terrainAnchor = minY <= maxY ? new BlockPos(center.x, center.y, center.z) : null;
        terrainCovered = ready && missing.isEmpty()
            && tiles.size() == (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        start = System.nanoTime();
        boolean lanternChanged = ready && budget.hasCpuTime() && budget.reserveTransfer(LanternSourceTexture.MAX_UPLOAD_BYTES)
            ? ClientLanternFrame.prepare(client, camera, lanterns) : ClientLanternFrame.clear();
        lanternNanos = System.nanoTime() - start;
        if (!budget.hasCpuTime()) captureOverruns++;
        var domain = ClientLanternFrame.active() ? new ReactiveRegion(originX - 2, originY - 2, originZ - 2,
            originX + extent + 2, originY + extent + 2, originZ + extent + 2) : null;
        if (lanternChanged || domain != null || lanternDomain != null) publishedSeedChanges = null;
        updateLanternDomain(domain, lanternChanged);
    }

    private void updateLanternDomain(ReactiveRegion domain, boolean sourceChanged) {
        var previous = lanternDomain;
        lanternDomain = domain;
        if (!sourceChanged && java.util.Objects.equals(previous, domain)) return;

        historyGeneration++;
        var influence = domain == null ? previous : domain.union(previous);
        if (influence != null) ClientTemporalFrame.includeLightingInfluence(influence);
    }

    private void advanceCaptures(Minecraft client, int modelRevision, SceneCaptureBudget budget) {
        long deadline = System.nanoTime() + CAPTURE_NANOS;
        int remaining = CELL_BUDGET;
        boolean exhausted = false;
        for (int i = 0; i < missing.size() && remaining > 0 && !exhausted && budget.hasCpuTime(); i++) {
            long key = missing.getLong(i);
            var tile = pending.get(key);
            if (tile == null) {
                if (pending.size() >= MAX_PENDING_TILES) continue;
                // A full atlas can only reuse rows that no uploaded cell references, so the refreshed tile goes unknown first.
                if (tiles.containsKey(key) && !faces.rowAvailable()) retire(key);
                tile = new OpticalTerrainTile(level, key, modelRevision);
                pending.put(key, tile);
            }

            var ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();
            var models = client.getModelManager().getBlockStateModelSet();
            while (tile.cursor < EMPTY_TILE.length && remaining > 0) {
                if (!budget.hasCpuTime() || System.nanoTime() - deadline >= 0) {
                    exhausted = true;
                    break;
                }
                captureCell(client, tile, ids, models, tile.cursor++);
                remaining--;
            }
            if (tile.cursor == EMPTY_TILE.length) {
                pending.remove(key);
                if (tile.stillCurrent(level)) {
                    var readyTile = tile.freeze();
                    // Otherwise the refreshed tile keeps its rows until its replacement is uploaded.
                    queueTileUpdate(key, readyTile, tiles.put(key, readyTile.resident()));
                } else {
                    tile.release(faces);
                }
            }
        }
    }

    private void captureCell(Minecraft client, OpticalTerrainTile tile,
            it.unimi.dsi.fastutil.objects.Object2IntMap<BlockState> ids,
            net.minecraft.client.renderer.block.BlockStateModelSet models, int index) {
        int dx = index % SIZE, dy = index / SIZE % SIZE, dz = index / (SIZE * SIZE);
        var position = tile.position;
        var neighbor = tile.neighbor;
        var state = tile.section.getBlockState(dx, dy, dz);
        position.set(tile.x * SIZE + dx, tile.y * SIZE + dy, tile.z * SIZE + dz);
        int emission = state.getLightEmission();
        int unknown = RendererContract.SCENE_ID_MASK;
        int material = state.isAir() ? 0 : ids == null ? unknown : ids.getOrDefault(state, unknown);
        int cube = 0;
        int cull = 0;
        if (state.getRenderShape() == RenderShape.MODEL) tile.modelCandidates++;
        if (state.getRenderShape() == RenderShape.MODEL
                && state.getFluidState().isEmpty() && !state.hasBlockEntity() && !state.hasOffsetFunction()) {
            var model = models.get(state);
            if (model != models.missingModel()) {
                int modelSlot = faces.index(model, state.getSeed(position));
                tile.needsModelSlot |= modelSlot < 0;
                cube = Math.max(0, modelSlot);
                cull = enabledFaces(state, position, neighbor, tile.chunk, faces.cullFaces(cube));
                if (cull < 0 || !overhangsBuried(position, neighbor, tile.chunk, faces.overhangFaces(cube))) {
                    cube = 0;
                    cull = 0;
                }
            }
        }
        if (faces.isExactCube(cube)) tile.cubeCells++;
        else if (cube != 0) tile.meshCells++;
        if (cube != 0 && !tile.models.get(cube)) {
            tile.models.set(cube);
            faces.pin(cube);
            tile.animatedAtlas |= faces.hasAnimatedSprite(cube);
        }
        boolean empty = state.isAir() || state.is(Blocks.LIGHT) && state.getFluidState().isEmpty();
        int tintIndex = faces.tintIndex(cube);
        var tint = tintIndex < 0 ? null : client.getBlockColors().getTintSource(state, tintIndex);
        tile.materials[2 * index] = (material & RendererContract.SCENE_ID_MASK) | (emission << RendererContract.SCENE_EMISSION_SHIFT);
        tile.materials[2 * index + 1] = tint == null ? -1 : tint.colorInWorld(state, level, position);
        tile.validity[index] = RendererContract.SCENE_PRESENT | (cube << RendererContract.SCENE_CUBE_SHIFT)
            | (empty ? RendererContract.SCENE_EMPTY : 0)
            | cull << RendererContract.SCENE_TERRAIN_CULL_SHIFT
            | OpticalWater.flatHeight(level, position, state, neighbor) << RendererContract.SCENE_WATER_HEIGHT_SHIFT
            | level.getBrightness(LightLayer.BLOCK, position) << RendererContract.SCENE_BLOCK_LIGHT_SHIFT
            | level.getBrightness(LightLayer.SKY, position) << RendererContract.SCENE_SKY_LIGHT_SHIFT
            | faces.generation(cube) << RendererContract.SCENE_CUBE_GENERATION_SHIFT;
    }

    private int enabledFaces(BlockState state, BlockPos position, BlockPos.MutableBlockPos neighbor, LevelChunk chunk, int faces) {
        if (faces == 0) return 0;
        int enabled = 0;
        for (var face : DIRECTIONS) {
            int bit = 1 << face.get3DDataValue();
            if ((faces & bit) == 0) continue;

            var adjacent = adjacentState(position, neighbor, chunk, face);
            if (adjacent == null) return -1;
            if (Block.shouldRenderFace(state, adjacent, face)) enabled |= bit;
        }
        return enabled;
    }

    // Traversal tests a model only in its own cell, so overhangs must stay behind a neighbor's full face.
    private boolean overhangsBuried(BlockPos position, BlockPos.MutableBlockPos neighbor, LevelChunk chunk, int faces) {
        for (var face : DIRECTIONS) {
            if ((faces & 1 << face.get3DDataValue()) == 0) continue;
            var adjacent = adjacentState(position, neighbor, chunk, face);
            if (adjacent == null || !adjacent.isFaceSturdy(level, neighbor, face.getOpposite())) return false;
        }
        return true;
    }

    private BlockState adjacentState(BlockPos position, BlockPos.MutableBlockPos neighbor, LevelChunk chunk, Direction face) {
        neighbor.setWithOffset(position, face);
        int x = neighbor.getX() >> 4, z = neighbor.getZ() >> 4;
        var adjacent = x == chunk.getPos().x() && z == chunk.getPos().z()
            ? chunk : level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
        return adjacent == null ? null : adjacent.getBlockState(neighbor);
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

    private void queueTileUpdate(long key, Tile tile, ResidentTile previous) {
        long slot = textureSlot(key);
        dirtySlots.put(slot, tile);
        if (previous != null) superseded.computeIfAbsent(slot, ignored -> new java.util.ArrayList<>()).add(previous);
        int x = SectionPos.x(key) * SIZE, y = SectionPos.y(key) * SIZE, z = SectionPos.z(key) * SIZE;
        pendingSeedChanges = pendingSeedChanges == null
            ? new SeedChanges(x, y, z, x + SIZE - 1, y + SIZE - 1, z + SIZE - 1)
            : pendingSeedChanges.include(x, y, z);
    }

    private void retire(long key) {
        var partial = pending.remove(key);
        if (partial != null) partial.release(faces);
        var tile = tiles.remove(key);
        if (tile != null) queueTileUpdate(key, null, tile);
    }

    private void release(ResidentTile tile) {
        for (int model : tile.models()) faces.release(model);
    }

    private boolean upload(SceneCaptureBudget budget) {
        try (var unpack = new OpticalPixelUnpack()) {
            actorReady = actors != null && actors.upload(budget);
            if (!budget.reserveTransfer(faces.uploadBytes())) return false;
            faces.upload(atlasFaces.getId());
            if (reset) {
                GL45C.glClearTexImage(validity.getId(), 0, GL45C.GL_RED_INTEGER, GL45C.GL_UNSIGNED_INT, (int[]) null);
                reset = false;
                pendingSeedChanges = null;
            }
            for (var it = dirtySlots.long2ObjectEntrySet().iterator(); it.hasNext();) {
                var entry = it.next();
                long key = entry.getLongKey();
                int x = SectionPos.x(key), y = SectionPos.y(key), z = SectionPos.z(key);
                var tile = entry.getValue();
                if (!budget.reserveTransfer(tile == null ? TILE_BYTES : 3 * TILE_BYTES)) return false;
                if (tile != null) {
                    GL45C.glTextureSubImage3D(baseline.getId(), 0, x, y, z, SIZE, SIZE, SIZE,
                        GL45C.GL_RG_INTEGER, GL45C.GL_UNSIGNED_INT, tile.materials());
                }
                GL45C.glTextureSubImage3D(validity.getId(), 0, x, y, z, SIZE, SIZE, SIZE,
                    GL45C.GL_RED_INTEGER, GL45C.GL_UNSIGNED_INT, tile == null ? EMPTY_TILE : tile.validity());
                var replaced = superseded.remove(key);
                if (replaced != null) replaced.forEach(this::release);
                it.remove();
            }
        }
        return true;
    }

    private void clearPending() {
        for (var tile : pending.values()) tile.release(faces);
        pending.clear();
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Optical publication requires the render thread");
    }

    public void close() {
        checkOwner();
        if (current == this) {
            current = null;
            ClientLanternFrame.clear();
        }
        if (actors != null) actors.close();
        if (lanterns != null) lanterns.close();
        captures.close();
        clearPending();
        faces.close();
        tiles.clear();
        dirtySlots.clear();
        superseded.clear();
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
        var client = Minecraft.getInstance();
        if (!client.isSameThread()) {
            client.execute(() -> invalidateSection(level, section));
        } else if (current != null && current.level == level) {
            current.retire(section);
        }
    }

    public static void invalidateChunk(ClientLevel level, int x, int z) {
        if (current == null || current.level != level) return;
        for (var it = current.pending.long2ObjectEntrySet().iterator(); it.hasNext();) {
            var tile = it.next().getValue();
            if (Math.abs(tile.x - x) <= 1 && Math.abs(tile.z - z) <= 1) {
                tile.release(current.faces);
                it.remove();
            }
        }
        for (var it = current.tiles.keySet().iterator(); it.hasNext();) {
            long key = it.nextLong();
            if (Math.abs(SectionPos.x(key) - x) <= 1 && Math.abs(SectionPos.z(key) - z) <= 1) {
                current.queueTileUpdate(key, null, current.tiles.get(key));
                it.remove();
            }
        }
    }

    public static boolean ready() {
        var view = ClientRenderView.current();
        return view != null && (view.primary() ? current != null && current.ready && ClientTemporalFrame.current().interactive()
            : view.optical != null);
    }

    public static int lanternTexture() {
        var lanterns = viewLanterns();
        return lanterns == null ? 0 : lanterns.texture();
    }

    public static int lanternGeneration() {
        var lanterns = viewLanterns();
        return lanterns != null && ClientLanternFrame.active() ? lanterns.generation() : 0;
    }

    private static LanternSourceTexture viewLanterns() {
        if (!ready()) return null;
        var capture = ClientRenderView.current().optical;
        return capture == null ? current.lanterns : capture.lanterns();
    }

    public static boolean usesAnimatedAtlas() {
        return ready() && scene().animatedAtlas;
    }

    public static boolean actorJournalUnavailable() {
        return !traceable() || ClientRenderView.current().optical != null || !current.actors.journalAvailable();
    }

    public static boolean traceable() {
        if (!ready()) return false;
        var view = ClientRenderView.current();
        return view.primary() ? current.actorReady : view.kind == ClientRenderView.Kind.PANORAMA || view.optical.actors() != null;
    }

    public static boolean includesActors() {
        var view = ClientRenderView.current();
        return view == null || view.kind != ClientRenderView.Kind.PANORAMA;
    }

    private SceneActorMeshes viewActors() {
        var view = ClientRenderView.current();
        if (view == null || view.primary()) return actorReady ? actors : null;
        var capture = view.optical;
        return capture != null && capture.terrain().owner() == this ? capture.actors() : null;
    }

    public int actorMeshTexture() {
        var selected = viewActors();
        return selected == null ? 0 : selected.mesh();
    }

    public int actorAtlasTexture() {
        var selected = viewActors();
        return selected == null ? 0 : selected.atlas();
    }

    private static IrisOpticalScene scene() {
        var capture = ClientRenderView.current().optical;
        return capture == null ? current : capture.terrain().owner();
    }

    public static Vector3i viewAnchor() {
        if (!ready()) return new Vector3i();
        var capture = ClientRenderView.current().optical;
        var anchor = capture == null ? current.terrainAnchor : capture.terrain().anchor();
        return new Vector3i(anchor.getX(), anchor.getY(), anchor.getZ());
    }

    public String captureStatus() {
        var view = ClientRenderView.current();
        if (view != null && !view.primary()) return "view=" + view.kind + " optical=" + view.opticalStatus;
        return "epoch=" + opticalEpoch + " generation=" + historyGeneration + " tiles=" + tiles.size()
            + " pending=" + pending.size() + " candidates=" + missing.size() + " overruns=" + captureOverruns
            + " transferDeferred=" + transferDeferred + (actors == null ? "" : actors.captureStatus());
    }

    public void recordTimings(ShaderGpuTimings timings) {
        if (ClientRenderView.alternate()) return;
        timings.recordCpu("terrain capture", terrainNanos);
        if (actors != null) actors.recordTimings(timings);
        timings.recordCpu("optical uploads", uploadNanos);
        timings.recordCpu("lantern capture and upload", lanternNanos);
    }

    public static String localCoverageReport() {
        var scene = current;
        if (scene == null || !scene.ready || scene.level != Minecraft.getInstance().level)
            return "Veiled client optical coverage is unavailable.";
        scene.checkOwner();
        var fingerprint = Hashing.sha256().newHasher();
        Minecraft.getInstance().getResourceManager().listPacks().forEach(pack ->
            fingerprint.putString(pack.packId(), StandardCharsets.UTF_8).putByte((byte) 0));
        var resident = new BitSet();
        int candidates = 0, cubes = 0, meshes = 0;
        for (var tile : scene.tiles.values()) {
            candidates += tile.modelCandidates();
            cubes += tile.cubeCells();
            meshes += tile.meshCells();
            for (int model : tile.models()) resident.set(model);
        }
        scene.faces.addCoverageEvidence(resident, fingerprint);
        int controls = ReflectionControlAtlas.addCoverageEvidence(fingerprint);
        int fullWeightWidth = Math.max(0, scene.extent - 2 * RendererContract.LPV_DIRECT_FULL_WEIGHT_INSET);
        String report = "Veiled client optical coverage, " + scene.captureStatus() + " asset evidence=" + fingerprint.hash()
            + " light volume width=" + scene.extent + " maximum full traced light width=" + fullWeightWidth
            + " baked cubes=" + cubes + " baked meshes=" + meshes + " unverified model cells=" + (candidates - cubes - meshes)
            + " validated reflection sprites=" + controls;
        LogUtils.getLogger().info(report);
        return report;
    }

    public static int historyGeneration() {
        return ready() ? scene().historyGeneration : 0;
    }

    public static int reflectionSceneSerial() {
        return ready() && ClientRenderView.current().primary() ? current.reflectionSceneSerial : 0;
    }

    public static Vector3i dirtySeedMin() {
        var changes = ready() && ClientRenderView.current().primary() ? current.publishedSeedChanges : null;
        return changes == null ? new Vector3i(1) : new Vector3i(changes.minX(), changes.minY(), changes.minZ());
    }

    public static Vector3i dirtySeedMax() {
        var changes = ready() && ClientRenderView.current().primary() ? current.publishedSeedChanges : null;
        return changes == null ? new Vector3i() : new Vector3i(changes.maxX(), changes.maxY(), changes.maxZ());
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
