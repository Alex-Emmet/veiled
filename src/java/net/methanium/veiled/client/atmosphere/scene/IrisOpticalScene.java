package net.methanium.veiled.client.atmosphere.scene;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Objects;
import java.util.Set;
import net.irisshaders.iris.gl.image.GlImage;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.uniforms.CameraUniforms;
import net.methanium.veiled.client.atmosphere.ClientLanternFrame;
import net.methanium.veiled.client.atmosphere.LanternSourceTexture;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.ShaderGpuTimings;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.ResidentTile;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.SeedChanges;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.Tile;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ReactiveRegion;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.joml.Vector2f;
import org.joml.Vector3i;
import org.joml.Vector4i;
import org.lwjgl.opengl.GL45C;

public final class IrisOpticalScene {
    private static final int SIZE = RendererContract.SCENE_TILE_SIZE;
    private static final int MAX_PENDING_TILES = 2;
    private static final int CELL_BUDGET = Math.clamp(Integer.getInteger("veiled.shader.captureCells", 2048), 1, 8192);
    private static final long CAPTURE_NANOS = 2_000_000;
    private static final long TILE_BYTES = (long) SIZE * SIZE * SIZE * Integer.BYTES;
    private static final int[] EMPTY_TILE = new int[SIZE * SIZE * SIZE];
    private static final int FACE_WIDTH = RendererContract.SCENE_TERRAIN_WIDTH;
    private static IrisOpticalScene current;

    private final GlImage baseline, validity, atlasFaces;
    private final SceneActorMeshes actors;
    private final LanternSourceTexture lanterns;
    private final OpticalCaptureViews captures;
    private final int extent, textureSize;
    private final BakedCubeFaces faces = new BakedCubeFaces();
    private final Long2ObjectOpenHashMap<Tile> tiles = new Long2ObjectOpenHashMap<>();
    private final RetainedOpticalTerrain retained;
    private final Long2ObjectOpenHashMap<OpticalTerrainTile> pending = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<Tile> dirtySlots = new Long2ObjectOpenHashMap<>();
    // Superseded tiles keep their rows leased until the upload replacing or clearing their slot is issued.
    private final Long2ObjectOpenHashMap<java.util.List<ResidentTile>> superseded = new Long2ObjectOpenHashMap<>();
    private final LongArrayList missing = new LongArrayList();
    private final LongOpenHashSet preferred = new LongOpenHashSet();
    private final Thread owner = Thread.currentThread();
    private ClientLevel level;
    private int opticalEpoch;
    private int biomeBlendRadius;
    private boolean reset, ready, failed, animatedAtlas;
    private int historyGeneration;
    private int reflectionSceneSerial;
    private int reflectionOpticalGeneration;
    private long reflectionActorEpoch;
    private long terrainGeneration;
    private BlockPos terrainAnchor;
    private boolean terrainCovered, casterIndependentTerrain;
    private long captureOverruns;
    private long terrainNanos, uploadNanos, lanternNanos;
    private boolean actorReady, transferDeferred;
    private ClientOpticalCaptureHints.Exterior exterior;
    private boolean exteriorGeometryCompatible;
    private int exteriorResourceEpoch, exteriorRevision;
    private ReactiveRegion lanternDomain;
    private SeedChanges pendingSeedChanges, publishedSeedChanges;

    public record TerrainSnapshot(IrisOpticalScene owner, int epoch, long generation, BlockPos anchor,
            boolean covered, boolean animatedAtlas) {}

    public IrisOpticalScene(Set<GlImage> images, int extent, boolean useActorSamplers) {
        baseline = find(images, "veiledOpticalBaseline");
        validity = find(images, "veiledOpticalValidity");
        atlasFaces = find(images, "veiledSceneCubeFaces");
        this.extent = extent;
        textureSize = extent + SIZE;
        int tilesPerAxis = textureSize / SIZE;
        int retainedTiles = extent == RendererContract.LPV_REFERENCE_SIZE ? tilesPerAxis * tilesPerAxis : 16;
        retained = new RetainedOpticalTerrain(faces, retainedTiles);
        failed = !matches(baseline, textureSize, textureSize, textureSize, GL45C.GL_RG32UI)
            || !matches(validity, textureSize, textureSize, textureSize, GL45C.GL_R32UI)
            || !matches(atlasFaces, FACE_WIDTH, RendererContract.SCENE_CUBE_CAPACITY, 0, GL45C.GL_RGBA32UI)
            || !matches(find(images, "veiledLightSources"), RendererContract.lightSourceWidth(extent),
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
        var previousExterior = exterior;
        int previousOpticalEpoch = opticalEpoch;
        exterior = null;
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
            if (exterior != null && (previousOpticalEpoch != opticalEpoch || !Objects.equals(previousExterior, exterior))
                    && ++exteriorRevision <= 0) exteriorRevision = 1;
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
        return level == viewLevel && opticalEpoch == ClientShaderHistory.opticalEpoch() && anchor.equals(terrainAnchor)
            && biomeBlendRadius == Minecraft.getInstance().options.biomeBlendRadius().get();
    }

    private void update(Minecraft client, CameraRenderState camera) {
        var budget = SceneCaptureBudget.forPublication();
        actorReady = transferDeferred = false;
        terrainNanos = uploadNanos = lanternNanos = 0;
        int nextBlendRadius = client.options.biomeBlendRadius().get();
        if (level == client.level && biomeBlendRadius != nextBlendRadius) ClientShaderHistory.invalidateOpticalScene();
        int nextEpoch = ClientShaderHistory.opticalEpoch();
        if (level != client.level || opticalEpoch != nextEpoch) {
            level = client.level;
            opticalEpoch = nextEpoch;
            biomeBlendRadius = nextBlendRadius;
            clearPending();
            clearTiles();
            pendingSeedChanges = null;
            faces.reset();
            if (actors != null) actors.reset();
            reset = true;
        }
        var center = CameraUniforms.getCameraPositionInt(CameraUniforms.getUnshiftedCameraPosition());
        var exteriorCandidate = actors == null ? null : ClientOpticalCaptureHints.exterior(level, center.x >> 4, center.z >> 4);
        if (exteriorCandidate != null && exteriorResourceEpoch != nextEpoch) {
            exteriorResourceEpoch = nextEpoch;
            exteriorGeometryCompatible = ExteriorGeometrySources.compatible(client.getResourceManager());
        }
        if (exteriorGeometryCompatible) exterior = exteriorCandidate;
        int originX = center.x - extent / 2, originY = center.y - extent / 2, originZ = center.z - extent / 2;
        int minX = originX >> 4, maxX = (originX + extent - 1) >> 4;
        int minY = Math.max(originY >> 4, level.getMinSectionY());
        int maxY = Math.min((originY + extent - 1) >> 4, level.getMaxSectionY());
        int minZ = originZ >> 4, maxZ = (originZ + extent - 1) >> 4;
        var nextAnchor = minY <= maxY ? new BlockPos(center.x, center.y, center.z) : null;

        // Give terrain first use of the budget while the view is moving or the volume needs to refill.
        boolean actorsFirst = !reset && terrainCovered && dirtySlots.isEmpty()
            && nextAnchor != null && nextAnchor.equals(terrainAnchor);
        if (actorsFirst && !captureActors(client, camera, budget)) return;

        long start = System.nanoTime();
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
                var tile = tiles.get(key);
                retained.retain(key, tile);
                queueTileUpdate(key, null, tile.resident());
                it.remove();
            }
        }
        int modelRevision = faces.publishCompleted();
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
                for (int y = minY; y <= maxY; y++) {
                    long key = SectionPos.asLong(x, y, z);
                    var active = tiles.get(key);
                    var old = active == null ? null : active.resident();
                    if (old != null && old.chunk() == chunk) {
                        if (old.needsModelSlot() && old.modelRevision() != modelRevision) missing.add(key);
                        continue;
                    }
                    if (old != null) retire(key);
                    if (chunk != null && !restoreTile(key)) missing.add(key);
                }
            }
        }

        preferred.clear();
        for (int i = 0; i < missing.size(); i++) {
            long key = missing.getLong(i);
            if (ClientOpticalCaptureHints.prefers(level, key)) preferred.add(key);
        }
        missing.sort((long first, long second) -> {
            int partial = Boolean.compare(pending.containsKey(second), pending.containsKey(first));
            if (partial != 0) return partial;

            int firstDistance = distanceSquared(first, center.x, center.y, center.z);
            int secondDistance = distanceSquared(second, center.x, center.y, center.z);
            int firstBand = firstDistance / (SIZE * SIZE), secondBand = secondDistance / (SIZE * SIZE);
            if (firstBand == secondBand && firstBand > 0) {
                int evidence = Boolean.compare(preferred.contains(second), preferred.contains(first));
                if (evidence != 0) return evidence;
            }
            return Integer.compare(firstDistance, secondDistance);
        });
        advanceCaptures(client, modelRevision, budget);
        terrainNanos = System.nanoTime() - start;

        if (!actorsFirst && !captureActors(client, camera, budget)) return;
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
                animatedAtlas = tiles.values().stream().anyMatch(tile -> tile.resident().animatedAtlas());
            }
        }
        ready = !transferDeferred && !tiles.isEmpty();
        terrainAnchor = nextAnchor;
        terrainCovered = ready && missing.isEmpty()
            && tiles.size() == (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        casterIndependentTerrain = terrainCovered && tiles.values().stream().allMatch(tile -> tile.resident().inCellTerrain());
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

    private boolean captureActors(Minecraft client, CameraRenderState camera, SceneCaptureBudget budget) {
        if (actors == null || actors.capture(client, camera, extent, opticalEpoch, exterior != null, budget)) return true;

        updateLanternDomain(null, ClientLanternFrame.clear());
        ClientShaderHistory.invalidateOpticalScene();
        return false;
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
                retained.releaseForCapture();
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
                tile.captureCell(client, level, faces, ids, models, tile.cursor++);
                remaining--;
            }
            if (tile.cursor == EMPTY_TILE.length) {
                pending.remove(key);
                if (tile.stillCurrent(level)) {
                    var readyTile = tile.freeze();
                    // Otherwise the refreshed tile keeps its rows until its replacement is uploaded.
                    var previous = tiles.put(key, readyTile);
                    queueTileUpdate(key, readyTile, previous == null ? null : previous.resident());
                } else {
                    tile.release(faces);
                }
            }
        }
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
        pendingSeedChanges = SeedChanges.include(pendingSeedChanges, key);
    }

    private void retire(long key) {
        var partial = pending.remove(key);
        if (partial != null) partial.release(faces);
        retained.invalidate(key);
        var tile = tiles.remove(key);
        if (tile != null) queueTileUpdate(key, null, tile.resident());
    }

    private boolean restoreTile(long key) {
        var tile = retained.take(level, key);
        if (tile == null) return false;
        tiles.put(key, tile);
        queueTileUpdate(key, tile, null);
        return true;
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

    private void clearTiles() {
        tiles.clear();
        retained.clear();
        dirtySlots.clear();
        superseded.clear();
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
        clearTiles();
        faces.close();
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
                current.queueTileUpdate(key, null, current.tiles.get(key).resident());
                it.remove();
            }
        }
        current.retained.invalidateChunk(x, z);
    }

    public static boolean ready() {
        var view = ClientRenderView.current();
        return view != null && (view.primary() ? current != null && current.ready && ClientTemporalFrame.current().interactive()
            : view.optical != null);
    }

    public static boolean terrainPublished(ClientLevel level, BlockPos... positions) {
        var scene = current;
        if (scene == null || scene.level != level || !scene.ready || scene.transferDeferred) return false;
        scene.checkOwner();
        for (var position : positions) {
            long key = SectionPos.asLong(position);
            if (!scene.tiles.containsKey(key) || scene.pending.containsKey(key)) return false;
        }
        return true;
    }

    public static long restoredTerrainTiles(ClientLevel level) {
        var scene = current;
        if (scene == null || scene.level != level) return 0;
        scene.checkOwner();
        return scene.retained.restorations();
    }

    public static boolean casterIndependentTerrain() {
        return current != null && current.ready && current.casterIndependentTerrain && !ClientRenderView.alternate();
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

    public static Vector4i exteriorDescriptor() {
        // JOML's default Vector4i has w = 1, which the shader would read as a proof revision.
        if (!traceable() || !ClientRenderView.current().primary() || current.exterior == null) return new Vector4i(0, 0, 0, 0);
        var proof = current.exterior;
        var chunk = proof.chunk().getPos();
        return new Vector4i(chunk.x() << 4, proof.floorY(), chunk.z() << 4, current.exteriorRevision);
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
            + " " + retained.status() + " casterIndependent=" + casterIndependentTerrain
            + " pending=" + pending.size() + " candidates=" + missing.size() + " overruns=" + captureOverruns
            + " transferDeferred=" + transferDeferred + " publishedHints=" + ClientOpticalCaptureHints.status(level)
            + " preferredTiles=" + preferred.size() + (actors == null ? "" : actors.captureStatus());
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
        int proofRevision = scene.actorReady && scene.exterior != null ? scene.exteriorRevision : 0;
        return OpticalCoverageReport.describe(scene.tiles.values(), scene.faces, scene.extent, scene.captureStatus(), proofRevision);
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
