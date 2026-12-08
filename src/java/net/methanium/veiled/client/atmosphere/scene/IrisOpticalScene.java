package net.methanium.veiled.client.atmosphere.scene;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Objects;
import java.util.Set;
import net.methanium.veiled.client.atmosphere.scene.model.BakedCubeFaces;
import net.irisshaders.iris.gl.image.GlImage;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.uniforms.CameraUniforms;
import net.methanium.veiled.client.atmosphere.ClientLanternFrame;
import net.methanium.veiled.client.atmosphere.LanternSourceTexture;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.ShaderGpuTimings;
import net.methanium.veiled.client.atmosphere.scene.OpticalTerrainTile.Tile;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ReactiveRegion;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.joml.Vector2f;
import org.joml.Vector3i;
import org.joml.Vector4i;

public final class IrisOpticalScene {
    private static final int SIZE = RendererContract.SCENE_TILE_SIZE;
    private static final int MAX_PENDING_TILES = 2;
    private static final int CELL_BUDGET = Math.clamp(Integer.getInteger("veiled.shader.captureCells", 2048), 1, 8192);
    private static final long CAPTURE_NANOS = 2_000_000;
    private static final int TILE_CELLS = SIZE * SIZE * SIZE;
    private static IrisOpticalScene current;
    private static long nextWorldSession;

    private final OpticalTerrainUploads uploads;
    private final SceneActorMeshes actors;
    private final LanternSourceTexture lanterns;
    private final OpticalCaptureViews captures;
    private final int extent, captureExtent;
    private final BakedCubeFaces faces = new BakedCubeFaces();
    private final OpticalTerrainPublication publication;
    private final RetainedOpticalTerrain retained;
    private final OpticalTileChanges tileChanges = new OpticalTileChanges();
    private final OpticalChangePublication changes = new OpticalChangePublication();
    private final Long2ObjectOpenHashMap<OpticalTerrainTile> pending = new Long2ObjectOpenHashMap<>();
    private final LongArrayList missing = new LongArrayList();
    private final LongOpenHashSet preferred = new LongOpenHashSet();
    private final Thread owner = Thread.currentThread();
    private ClientLevel level;
    private int opticalEpoch;
    private ClientOpticalCaptureHints.CompilationKey authoredCompilation;
    private int biomeBlendRadius;
    private boolean ready, failed, animatedAtlas;
    private int historyGeneration;
    private int sourceGeneration;
    private int reflectionSceneSerial;
    private long worldSession;
    private PrimaryPublication lastPublication;
    private int reflectionOpticalGeneration;
    private long reflectionActorEpoch;
    private long terrainGeneration;
    private BlockPos terrainAnchor;
    private boolean terrainCovered, casterIndependentTerrain;
    private long captureOverruns;
    private long terrainNanos, uploadNanos, lanternNanos;
    private boolean actorReady, transferDeferred;
    private ActorShadowHistory actorShadowHistory;
    private boolean actorShadowHistoryStable;
    private ClientOpticalCaptureHints.Exterior exterior;
    private boolean exteriorGeometryCompatible;
    private int exteriorResourceEpoch, exteriorRevision;
    private ReactiveRegion lanternDomain;

    public record PrimaryPublication(long worldSession, long viewSerial, int opticalEpoch,
            int sourceRevision, int lightingRevision, long terrainRevision, boolean ready, boolean actorReady,
            boolean transferDeferred, int pendingGeometryTiles, int pendingLightTiles) {}

    public record TerrainSnapshot(IrisOpticalScene owner, int epoch, long generation, BlockPos anchor,
            boolean covered, boolean animatedAtlas) {}

    public IrisOpticalScene(Set<GlImage> images, int extent, boolean useActorSamplers) {
        this.extent = extent;
        publication = new OpticalTerrainPublication(faces.atlas(), tileChanges, changes::visibilityChanged);
        uploads = new OpticalTerrainUploads(images, extent, faces.atlas(), publication, tileChanges, changes::visibilityChanged);
        captureExtent = uploads.captureExtent();
        int tilesPerAxis = captureExtent / SIZE + 1;
        int retainedTiles = extent == RendererContract.LPV_REFERENCE_SIZE ? tilesPerAxis * tilesPerAxis : 16;
        retained = new RetainedOpticalTerrain(faces.atlas(), retainedTiles);
        failed = !uploads.available();
        actors = failed || !useActorSamplers ? null : SceneActorMeshes.allocate();
        lanterns = failed ? null : LanternSourceTexture.allocate();
        captures = new OpticalCaptureViews(extent, actors != null, lanterns != null);
        if (failed) LogUtils.getLogger().warn("Veiled direct lighting will use the lightmap because its optical textures are unavailable");
    }

    public void publish(ShaderGpuTimings.Capture capture) {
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
        var previousShadowHistory = actorShadowHistory;
        actorShadowHistory = null;
        actorShadowHistoryStable = false;
        ready = false;
        lastPublication = null;
        var previousExterior = exterior;
        int previousOpticalEpoch = opticalEpoch;
        exterior = null;
        changes.withdraw();
        var camera = ClientTemporalFrame.currentCamera();
        var client = Minecraft.getInstance();
        if (failed || camera == null || !ClientTemporalFrame.current().interactive() || client.level == null) {
            if (actors != null) actors.skipPublication();
            updateLanternDomain(null, ClientLanternFrame.clear());
            return;
        }
        var budget = SceneCaptureBudget.forPublication(capture);
        try {
            update(client, camera, budget);
            if (exterior != null && (previousOpticalEpoch != opticalEpoch || !Objects.equals(previousExterior, exterior))) {
                if (exteriorRevision == RendererContract.REFLECTION_EXACT_INTEGER) {
                    ClientShaderHistory.invalidate();
                    exteriorRevision = 0;
                }
                exteriorRevision++;
            }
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
            var temporal = ClientTemporalFrame.current();
            if (temporal.active() && camera.pos.equals(client.gameRenderer.mainCamera().position())
                    && terrainCovered && !animatedAtlas && !transferDeferred && uploads.pendingTiles() == 0
                    && !tileChanges.hasLightUpdates() && actorReady && actors.journalAvailable()
                    && ClientLanternFrame.sourceHistoryComplete()) {
                actorShadowHistory = new ActorShadowHistory(ClientRenderView.serial(), camera.pos, opticalEpoch,
                    terrainGeneration, sourceGeneration, actorEpoch, actors.journalRevision());
                actorShadowHistoryStable = temporal.consecutive() && actorShadowHistory.follows(previousShadowHistory)
                    && actors.journalUnchangedSince(previousShadowHistory.journalRevision());
            }
        } catch (RuntimeException failure) {
            updateLanternDomain(null, ClientLanternFrame.clear());
            clearPending();
            failed = true;
            ready = false;
            LogUtils.getLogger().warn("Unable to publish Veiled's optical volume", failure);
        } finally {
            lastPublication = new PrimaryPublication(worldSession, ClientRenderView.serial(), opticalEpoch,
                sourceGeneration, historyGeneration, terrainGeneration, ready, actorReady && ready,
                transferDeferred, pending.size() + uploads.pendingTiles(), tileChanges.pendingLightUpdates());
            if (capture != null) budget.record(capture, ready && (actors == null || actorReady), captureStatus());
        }
    }

    TerrainSnapshot captureSnapshot(ClientLevel viewLevel, BlockPos anchor) {
        if (!ready || uploads.pendingTiles() != 0 || tileChanges.hasLightUpdates() || !expectsTerrainAt(viewLevel, anchor)) return null;
        return new TerrainSnapshot(this, opticalEpoch, terrainGeneration, anchor, terrainCovered, animatedAtlas);
    }

    boolean expectsTerrainAt(ClientLevel viewLevel, BlockPos anchor) {
        var client = Minecraft.getInstance();
        return level == viewLevel && opticalEpoch == ClientShaderHistory.opticalEpoch() && anchor.equals(terrainAnchor)
            && biomeBlendRadius == client.options.biomeBlendRadius().get()
            && Objects.equals(authoredCompilation, ClientOpticalCaptureHints.compilationKey(viewLevel, opticalEpoch,
                client.getModelManager().getBlockStateModelSet()));
    }

    private void update(Minecraft client, CameraRenderState camera, SceneCaptureBudget budget) {
        actorReady = transferDeferred = false;
        terrainNanos = uploadNanos = lanternNanos = 0;
        uploads.beginFrame();
        int nextBlendRadius = client.options.biomeBlendRadius().get();
        if (level == client.level && biomeBlendRadius != nextBlendRadius) ClientShaderHistory.invalidateOpticalScene();
        int nextEpoch = ClientShaderHistory.opticalEpoch();
        var models = client.getModelManager().getBlockStateModelSet();
        var nextCompilation = ClientOpticalCaptureHints.compilationKey(client.level, nextEpoch, models);
        if (level != client.level || opticalEpoch != nextEpoch || !Objects.equals(authoredCompilation, nextCompilation)) {
            if (level != client.level) worldSession = ++nextWorldSession;
            level = client.level;
            opticalEpoch = nextEpoch;
            authoredCompilation = nextCompilation;
            biomeBlendRadius = nextBlendRadius;
            clearPending();
            clearTiles();
            changes.invalidate();
            faces.reset();
            if (actors != null) actors.reset();
            publication.reset(level, opticalEpoch);
        }
        var center = CameraUniforms.getCameraPositionInt(CameraUniforms.getUnshiftedCameraPosition());
        var exteriorCandidate = actors == null ? null : ClientOpticalCaptureHints.exterior(level, center.x >> 4, center.z >> 4);
        if (exteriorCandidate != null && exteriorResourceEpoch != nextEpoch) {
            exteriorResourceEpoch = nextEpoch;
            exteriorGeometryCompatible = ExteriorGeometrySources.compatible(client.getResourceManager());
        }
        if (exteriorGeometryCompatible) exterior = exteriorCandidate;
        var near = OpticalTerrainBounds.around(center.x, center.y, center.z, extent, level);
        var resident = captureExtent == extent ? near : OpticalTerrainBounds.around(center.x, center.y, center.z, captureExtent, level);

        long start = System.nanoTime();
        long phase = budget.startPhase();
        missing.clear();
        for (var it = pending.long2ObjectEntrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            var tile = entry.getValue();
            if (!resident.contains(tile.x, tile.y, tile.z) || !tile.stillCurrent(level)) {
                tile.release(faces.atlas());
                if (latest(entry.getLongKey()) == null) forgetTile(entry.getLongKey());
                it.remove();
            }
        }
        for (long key : publication.committed().keySet().toLongArray()) {
            if (resident.contains(key)) continue;
            retained.retain(key, publication.committed(key).tile());
            publication.invalidate(key, uploads.textureSlot(key));
            forgetTile(key);
        }
        for (var candidate : publication.candidates()) {
            long key = candidate.geometry().section();
            if (resident.contains(key)) continue;
            publication.cancel(candidate.geometry().slot());
            forgetTile(key);
        }
        budget.endPhase(SceneCaptureBudget.Phase.TERRAIN_DISCOVERY, phase);
        phase = budget.startPhase();
        int modelRevision = faces.publishCompleted();
        budget.endPhase(SceneCaptureBudget.Phase.MODEL_PUBLICATION, phase);
        phase = budget.startPhase();
        for (int z = resident.minZ(); z <= resident.maxZ(); z++) {
            for (int x = resident.minX(); x <= resident.maxX(); x++) {
                var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
                for (int y = resident.minY(); y <= resident.maxY(); y++) {
                    long key = SectionPos.asLong(x, y, z);
                    var active = latest(key);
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

        near.prioritize(level, center, missing, preferred, pending.keySet());
        budget.endPhase(SceneCaptureBudget.Phase.TERRAIN_DISCOVERY, phase);
        phase = budget.startPhase();
        advanceCaptures(client, models, modelRevision, budget);
        budget.endPhase(SceneCaptureBudget.Phase.TERRAIN_CAPTURE, phase);
        terrainNanos = System.nanoTime() - start;

        var result = OpticalTerrainPublication.PublicationResult.IDLE;
        if (uploads.hasWork()) {
            start = System.nanoTime();
            phase = budget.startPhase();
            result = uploads.upload(budget, this::retire);
            budget.endPhase(SceneCaptureBudget.Phase.UPLOAD, phase);
            uploadNanos = System.nanoTime() - start;
        }
        transferDeferred = result.deferred();
        if (result.geometryChanged()) {
            sourceGeneration++;
            changes.updateResidents(publication.committed(), faces.atlas());
        }
        boolean animationChanged = changes.publishAnimation();
        if (result.changed() || animationChanged) historyGeneration++;
        if (result.changed()) terrainGeneration++;
        int nearTiles = 0;
        boolean nearInCell = true;
        animatedAtlas = false;
        for (var entry : publication.committed().long2ObjectEntrySet()) {
            if (!near.contains(entry.getLongKey()) || !publication.current(entry.getValue().geometry())) continue;
            var tile = entry.getValue().tile().resident();
            nearTiles++;
            nearInCell &= tile.inCellTerrain();
            animatedAtlas |= tile.animatedAtlas();
        }
        ready = result.safetyInvalidationsComplete() && nearTiles > 0;
        terrainAnchor = near.size() > 0 ? new BlockPos(center.x, center.y, center.z) : null;
        terrainCovered = ready && nearTiles == near.size() && missing.longStream().noneMatch(near::contains);
        casterIndependentTerrain = terrainCovered && nearInCell;
        start = System.nanoTime();
        phase = budget.startPhase();
        boolean lanternChanged = ready && budget.hasCpuTime() && budget.reserveTransfer(LanternSourceTexture.MAX_UPLOAD_BYTES)
            ? ClientLanternFrame.prepare(client, camera, lanterns, budget::submitted) : ClientLanternFrame.clear();
        budget.endPhase(SceneCaptureBudget.Phase.LANTERN, phase);
        lanternNanos = System.nanoTime() - start;
        if (!budget.hasCpuTime()) captureOverruns++;
        updateLanternDomain(ClientLanternFrame.influence(), lanternChanged);
        // Footprints from unavailable frames accumulate until a sampleable descriptor carries their generations.
        if (ready) changes.publish();
        if (actors != null) {
            if (ready) actorReady = actors.publish(client, camera, extent, opticalEpoch, exterior != null, budget.forActors());
            else actors.skipPublication();
        }
    }

    private void updateLanternDomain(ReactiveRegion domain, boolean sourceChanged) {
        var previous = lanternDomain;
        lanternDomain = domain;
        if (!sourceChanged && java.util.Objects.equals(previous, domain)) return;

        historyGeneration++;
        sourceGeneration++;
        var influence = domain == null ? previous : domain.union(previous);
        if (influence != null) {
            changes.lanternChanged(influence);
            ClientTemporalFrame.includeLightingInfluence(influence);
        }
    }

    private void advanceCaptures(Minecraft client, BlockStateModelSet models, int modelRevision, SceneCaptureBudget budget) {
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
                if (latest(key) != null && !faces.atlas().rowAvailable()) retire(key);
                long slot = uploads.textureSlot(key);
                var geometry = tileChanges.geometry(key, slot);
                if (geometry == null) geometry = tileChanges.claim(level, opticalEpoch, key, slot);
                tile = new OpticalTerrainTile(geometry, modelRevision);
                pending.put(key, tile);
                if (preferred.contains(key) && budget.hasCpuTime() && System.nanoTime() - deadline < 0
                        && ClientOpticalCaptureHints.primeModel(level, key, models, faces)) remaining--;
            }

            var ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();
            while (tile.cursor < TILE_CELLS && remaining > 0) {
                if (!budget.hasCpuTime() || System.nanoTime() - deadline >= 0) {
                    exhausted = true;
                    break;
                }
                tile.captureCell(client, level, faces, ids, models, tile.cursor++);
                remaining--;
            }
            if (tile.cursor == TILE_CELLS) {
                pending.remove(key);
                if (tileChanges.current(tile.geometry, level, opticalEpoch) && tile.stillCurrent(level)) {
                    // A committed tile with this stamp stays sampleable until the candidate's replacement commits.
                    publication.stage(tile.geometry, tile.freeze());
                } else {
                    tile.release(faces.atlas());
                    if (latest(key) == null) forgetTile(key);
                }
            }
        }
    }

    private void forgetTile(long key) {
        tileChanges.forget(key, uploads.textureSlot(key));
    }

    private Tile latest(long key) {
        return publication.latest(key, uploads.textureSlot(key));
    }

    private void retire(long key) {
        var partial = pending.remove(key);
        if (partial != null) partial.release(faces.atlas());
        retained.invalidate(key);
        publication.invalidate(key, uploads.textureSlot(key));
        forgetTile(key);
    }

    private boolean restoreTile(long key) {
        var tile = retained.take(key, resident -> resident.stillCurrent(level, key));
        if (tile == null) return false;
        long slot = uploads.textureSlot(key);
        publication.stage(tileChanges.claim(level, opticalEpoch, key, slot), tile);
        return true;
    }

    private void clearPending() {
        for (var tile : pending.values()) tile.release(faces.atlas());
        pending.clear();
    }

    private void clearTiles() {
        retained.clear();
        publication.clear();
        tileChanges.clear();
        changes.clearResidents();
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

    public static void invalidateLightData(ClientLevel level, LightLayer layer, long section) {
        var client = Minecraft.getInstance();
        if (!client.isSameThread()) {
            client.execute(() -> invalidateLightData(level, layer, section));
        } else if (current != null && current.level == level
                && current.latest(section) != null) {
            current.tileChanges.lightChanged(section, layer);
        }
    }

    public static void invalidateChunk(ClientLevel level, int x, int z) {
        if (current == null || current.level != level) return;
        for (var it = current.pending.long2ObjectEntrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            var tile = entry.getValue();
            if (Math.abs(tile.x - x) <= 1 && Math.abs(tile.z - z) <= 1) {
                tile.release(current.faces.atlas());
                if (current.latest(entry.getLongKey()) == null) current.forgetTile(entry.getLongKey());
                it.remove();
            }
        }
        for (long key : current.publication.committed().keySet().toLongArray()) {
            if (Math.abs(SectionPos.x(key) - x) <= 1 && Math.abs(SectionPos.z(key) - z) <= 1) {
                current.publication.invalidate(key, current.uploads.textureSlot(key));
                current.forgetTile(key);
            }
        }
        for (var candidate : current.publication.candidates()) {
            long key = candidate.geometry().section();
            if (Math.abs(SectionPos.x(key) - x) <= 1 && Math.abs(SectionPos.z(key) - z) <= 1) {
                current.publication.invalidate(key, candidate.geometry().slot());
                current.forgetTile(key);
            }
        }
        current.retained.invalidateChunk(x, z);
    }

    public static boolean ready() {
        var view = ClientRenderView.current();
        return view != null && (view.primary() ? current != null && current.ready && ClientTemporalFrame.current().interactive()
            : view.optical != null);
    }

    public static PrimaryPublication lastPrimaryPublication(ClientLevel level) {
        var scene = current;
        if (scene == null || scene.level != level || scene.opticalEpoch != ClientShaderHistory.opticalEpoch()) return null;

        scene.checkOwner();
        return scene.lastPublication;
    }

    public static boolean terrainPublished(ClientLevel level, BlockPos... positions) {
        var publication = lastPrimaryPublication(level);
        if (publication == null || !publication.ready()) return false;
        var scene = current;
        for (var position : positions) {
            long key = SectionPos.asLong(position);
            if (scene.pending.containsKey(key) || !scene.publication.settled(key, scene.uploads.textureSlot(key))) return false;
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

    public static boolean actorShadowHistoryStable() {
        var view = ClientRenderView.current();
        return view != null && view.primary() && current != null && current.actorShadowHistoryStable && ready()
            && current.actorShadowHistory.view() == ClientRenderView.serial();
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
        return "epoch=" + opticalEpoch + " generation=" + historyGeneration + " tiles=" + publication.committed().size()
            + " terrainExtent=" + captureExtent + " " + retained.status() + " casterIndependent=" + casterIndependentTerrain
            + " pending=" + pending.size() + " candidates=" + missing.size() + " overruns=" + captureOverruns
            + " transferDeferred=" + transferDeferred + " publishedHints=" + ClientOpticalCaptureHints.status(level)
            + " preferredTiles=" + preferred.size() + (actors == null ? "" : actors.captureStatus());
    }

    public void recordTimings(ShaderGpuTimings timings) {
        if (ClientRenderView.alternate()) return;
        timings.recordCpu("terrain capture", terrainNanos);
        if (actors != null) actors.recordTimings(timings);
        timings.recordCpu("optical uploads", uploadNanos, "uploaded tiles", uploads.uploadedTiles());
        timings.recordCpu("lantern capture and upload", lanternNanos);
    }

    public static String localCoverageReport() {
        var scene = current;
        if (scene == null || !scene.ready || scene.level != Minecraft.getInstance().level)
            return "Veiled client optical coverage is unavailable.";
        scene.checkOwner();
        int proofRevision = scene.actorReady && scene.exterior != null ? scene.exteriorRevision : 0;
        var tiles = scene.publication.committed().values().stream().map(OpticalTerrainPublication.CommittedTile::tile).toList();
        return OpticalCoverageReport.describe(tiles, scene.faces.atlas(), scene.extent, scene.captureStatus(), proofRevision);
    }

    public static int historyGeneration() {
        return ready() ? scene().historyGeneration : 0;
    }

    public static int sourceGeneration() {
        return ready() ? scene().sourceGeneration : 0;
    }

    public static int reflectionSceneSerial() {
        return ready() && ClientRenderView.current().primary() ? current.reflectionSceneSerial : 0;
    }

    static OpticalChangePublication.Snapshot publishedChanges() {
        return ready() && ClientRenderView.current().primary() ? current.changes.published() : null;
    }

    public static Vector2f worldHeightRange() {
        var level = Minecraft.getInstance().level;
        return level == null ? new Vector2f() : new Vector2f(level.getMinY(), level.getMaxY());
    }
}
