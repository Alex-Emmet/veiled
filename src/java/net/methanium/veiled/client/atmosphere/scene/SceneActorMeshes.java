package net.methanium.veiled.client.atmosphere.scene;

import static net.methanium.veiled.client.atmosphere.scene.SceneActorGeometry.store;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import net.irisshaders.iris.mixinterface.ModelStorage;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.ShaderGpuTimings;
import net.methanium.veiled.client.atmosphere.scene.ActorAtlas.Position;
import net.methanium.veiled.client.atmosphere.scene.SceneActorAssets.Asset;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.mixin.client.atmosphere.SceneModelPartAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.BlockModelFeatureRenderer;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.feature.FlameFeatureRenderer;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.feature.LeashFeatureRenderer;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.feature.MovingBlockFeatureRenderer;
import net.minecraft.client.renderer.feature.ShadowFeatureRenderer;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL45C;

final class SceneActorMeshes {
    private static final int WIDTH = SceneActorGeometry.WIDTH;
    private static final int TRIANGLE_START = RendererContract.SCENE_ACTOR_TRIANGLE_START;
    private static final int ATLAS_SIZE = RendererContract.SCENE_ACTOR_ATLAS_SIZE;
    private static final int INTS_PER_ROW = SceneActorGeometry.STRIDE;
    private static final int PART_WIDTH = RendererContract.SCENE_ACTOR_RIGID_ROW_WIDTH;
    private static final int PART_STRIDE = PART_WIDTH * 4;
    private static final int PART_CAPACITY = RendererContract.SCENE_ACTOR_PARTS;

    private final int mesh;
    private final ActorAtlas atlas;
    private final int[] rows = new int[INTS_PER_ROW * TRIANGLE_START];
    private final int[] parts = new int[PART_STRIDE * PART_CAPACITY];
    private final ActorTextureRows meshRows = new ActorTextureRows(WIDTH, TRIANGLE_START);
    private final ActorTextureRows partRows = new ActorTextureRows(PART_WIDTH, PART_CAPACITY);
    private final ActorSceneIndex index = new ActorSceneIndex();
    private final ActorJournalUpload journal = new ActorJournalUpload();
    private final SceneActorGeometry dynamic = new SceneActorGeometry();
    private final SceneActorAssets rigid = new SceneActorAssets();
    private final ActorEnvelopes envelopes = new ActorEnvelopes();
    private final ActorAppearanceRegistry identities = new ActorAppearanceRegistry();
    private final SceneActorHistory history = new SceneActorHistory();
    private final List<Appearance> appearance = new ArrayList<>();
    private boolean appearanceKnown;
    private final Matrix4f inverse = new Matrix4f();
    private final Matrix4f anchoredPose = new Matrix4f();
    private final Vector3f actorOffset = new Vector3f();
    private final Vector3f cameraOffset = new Vector3f();
    private final IdentityHashMap<Entity, Long> lastAttempt = new IdentityHashMap<>();
    private final IdentityHashMap<Entity, Long> lastPublication = new IdentityHashMap<>();
    private final List<Entity> captured = new ArrayList<>();
    private BlockPos anchor;
    private int anchorEpoch;
    private long captureFrame;
    private final Vector3f partLower = new Vector3f(), partUpper = new Vector3f();
    private final SubmitNodeStorage storage = new SubmitNodeStorage();
    private PoseStack modelPose = new PoseStack();
    private final QuadInstance quadInstance = new QuadInstance();
    private final Vector3f lower = new Vector3f(), upper = new Vector3f();
    private final SceneActorVertices vertices;
    private int actorCount, detailedCount, partCount;
    private boolean boundsOnly, unsupported, overflow;
    private boolean publicationFailureLogged;
    private int actorStarts, boundsOnlyCount;
    private boolean deferred;
    private long extractionNanos, geometryNanos;
    private long planningNanos;
    private int examinedActors;

    private SceneActorMeshes(int mesh, ActorAtlas atlas) {
        this.mesh = mesh;
        this.atlas = atlas;
        vertices = new SceneActorVertices(atlas, dynamic, actorOffset, lower, upper);
    }

    static SceneActorMeshes allocate() {
        int capacity = GL45C.glGetInteger(GL45C.GL_MAX_TEXTURE_SIZE);
        if (capacity < RendererContract.SCENE_ACTOR_MESH_WIDTH || capacity < RendererContract.SCENE_ACTOR_MESH_HEIGHT
                || capacity < ATLAS_SIZE) return null;
        int mesh = ActorAtlas.texture(RendererContract.SCENE_ACTOR_MESH_WIDTH, RendererContract.SCENE_ACTOR_MESH_HEIGHT,
            GL45C.GL_RGBA32UI);
        int atlas = ActorAtlas.texture(ATLAS_SIZE, ATLAS_SIZE, GL45C.GL_RGBA8);
        if (mesh != 0 && atlas != 0) return new SceneActorMeshes(mesh, new ActorAtlas(atlas));
        GL45C.glDeleteTextures(mesh);
        GL45C.glDeleteTextures(atlas);
        return null;
    }

    boolean journalAvailable() { return journal.complete(); }
    long journalEpoch() { return journal.epoch(); }
    long journalRevision() { return journal.revision(); }
    boolean journalUnchangedSince(long revision) { return journal.unchangedSince(revision); }
    void skipPublication() { journal.skip(); }

    int mesh() { return mesh; }
    int atlas() { return atlas.texture(); }

    void close() {
        GL45C.glDeleteTextures(mesh);
        atlas.close();
    }

    void reset() {
        atlas.reset();
        rigid.clear();
        identities.clear();
        journal.reset();
        meshRows.reset();
        partRows.reset();
        index.reset();
        lastAttempt.clear();
        lastPublication.clear();
        anchor = null;
    }

    boolean capture(Minecraft client, CameraRenderState camera, int extent, int resourceEpoch,
            boolean includeExterior, SceneCaptureBudget budget) {
        updateAnchor(camera);
        captureFrame++;
        lastAttempt.entrySet().removeIf(entry -> entry.getKey().isRemoved() || captureFrame - entry.getValue() > 256);
        lastPublication.keySet().retainAll(lastAttempt.keySet());
        captured.clear();
        actorCount = detailedCount = partCount = 0;
        actorStarts = boundsOnlyCount = 0;
        planningNanos = extractionNanos = geometryNanos = 0;
        examinedActors = 0;
        deferred = false;
        history.begin();
        journal.begin();
        boolean journalComplete = true;
        ActorChangeJournal.Bounds mergedBounds = null;
        dynamic.clear();
        rigid.beginFrame();
        overflow = false;
        identities.pruneRemoved();
        atlas.beginFrame(budget, resourceEpoch);

        double radius = extent / 2.0 + 4.0;
        var level = client.level;
        var dispatcher = client.getEntityRenderDispatcher();
        long startPlanning = System.nanoTime();
        var plan = ActorCandidatePlanner.plan(ClientActorMembership.forLevel(level), entity -> visibleToViewer(client, entity),
            camera.pos, radius, RendererContract.SCENE_ACTOR_BOUNDS, budget,
            entity -> lastAttempt.getOrDefault(entity, 0L), entity -> lastPublication.getOrDefault(entity, 0L));
        planningNanos = System.nanoTime() - startPlanning;
        examinedActors = plan.examined();
        if (!plan.complete()) deferred = overflow = true;
        for (int candidateIndex = 0; candidateIndex < plan.candidates().size(); candidateIndex++) {
            var candidate = plan.candidates().get(candidateIndex);
            boolean evicted = candidateIndex >= plan.detailed();
            var entity = candidate.entity();
            if (entity.isRemoved() || !visibleToViewer(client, entity)) continue;
            if (!budget.tryStartActor()) {
                deferred = overflow = true;
                break;
            }
            actorStarts++;
            if (!evicted) lastAttempt.put(entity, captureFrame);

            int firstTriangle = dynamic.count;
            int firstPart = partCount;
            int historyMark = history.beginActor();
            // Bounds-only envelopes, such as invisible actors' equipment, do not use the detailed quota.
            boundsOnly = evicted || !candidate.near() || detailedCount >= RendererContract.SCENE_ACTOR_LIMIT
                || actorCount == RendererContract.SCENE_ACTOR_BOUNDS - 1;
            unsupported = false;
            vertices.beginActor();
            appearance.clear();
            appearanceKnown = true;
            lower.set(Float.POSITIVE_INFINITY);
            upper.set(Float.NEGATIVE_INFINITY);
            EntityRenderState state;
            try {
                long start = System.nanoTime();
                float partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(!level.tickRateManager().isEntityFrozen(entity));
                state = dispatcher.extractEntity(entity, partialTick);
                // Invisible actors can still submit held items, so their submitted geometry stays an unresolved envelope.
                if (state.isInvisible) boundsOnly = true;
                state.nameTag = null;
                state.scoreText = null;
                state.outlineColor = 0;
                actorOffset.set((float) (state.x - anchor.getX()), (float) (state.y - anchor.getY()),
                    (float) (state.z - anchor.getZ()));
                // Submit in actor-local coordinates so camera translation cannot change the captured pose.
                dispatcher.submit(state, camera, 0, 0, 0, new PoseStack(), storage);
                long submitted = System.nanoTime();
                extractionNanos += submitted - start;
                storage.drainPhases(phase -> phase.sortInto((node, ordered) -> capture(client, node)));
                geometryNanos += System.nanoTime() - submitted;
            } catch (RuntimeException failure) {
                state = null;
                unsupported = true;
                storage.getSubmitsPerOrder().clear();
                modelPose = new PoseStack();
            }

            if (atlas.takeTransferDeferred()) {
                deferred = true;
                boundsOnly = true;
            }

            if (unsupported || vertices.unsupported() || !actorOffset.isFinite()) {
                overflow = true;
                discardActor(firstTriangle, firstPart, historyMark);
                continue;
            }

            boolean hasDynamic = dynamic.count > firstTriangle;
            boolean outside = lower.x + actorOffset.x - cameraOffset.x > radius || upper.x + actorOffset.x - cameraOffset.x < -radius
                    || lower.y + actorOffset.y - cameraOffset.y > radius || upper.y + actorOffset.y - cameraOffset.y < -radius
                    || lower.z + actorOffset.z - cameraOffset.z > radius || upper.z + actorOffset.z - cameraOffset.z < -radius;
            if (!lower.isFinite() || !upper.isFinite() || outside && !includeExterior
                    || !boundsOnly && !hasDynamic && partCount == firstPart) {
                discardActor(firstTriangle, firstPart, historyMark);
                continue;
            }
            var worldBounds = new ActorChangeJournal.Bounds(
                Math.nextDown(state.x + lower.x), Math.nextDown(state.y + lower.y), Math.nextDown(state.z + lower.z),
                Math.nextUp(state.x + upper.x), Math.nextUp(state.y + upper.y), Math.nextUp(state.z + upper.z));
            if (!evicted) captured.add(entity);
            if (outside) boundsOnly = true;
            if (evicted || actorCount == RendererContract.SCENE_ACTOR_BOUNDS - 1) {
                mergedBounds = mergedBounds == null ? worldBounds : mergedBounds.union(worldBounds);
                boundsOnlyCount++;
                discardActor(firstTriangle, firstPart, historyMark);
                continue;
            }
            int row = ++actorCount * INTS_PER_ROW;
            Arrays.fill(rows, row, row + INTS_PER_ROW, 0);
            int identity = row + RendererContract.SCENE_ACTOR_IDENTITY_TEXEL * 4;
            identities.write(entity, !boundsOnly && appearanceKnown ? appearance : null, rows, identity);
            int actorKey = rows[identity];
            boolean unchanged = false;
            if (boundsOnly || hasDynamic || rows[identity + 1] == 0) {
                history.rewind(historyMark);
            } else {
                unchanged = history.finishActor(historyMark, firstPart, partCount, actorKey, rows[identity + 1],
                    state.x, state.y, state.z, rigid.generation(), parts, journal.followsCompletePublication());
            }
            if (actorKey == 0 || !journal.add(actorKey, worldBounds, unchanged)) {
                journalComplete = false;
            }
            lower.add(actorOffset);
            upper.add(actorOffset);
            store(rows, row, Math.nextDown(lower.x), Math.nextDown(lower.y), Math.nextDown(lower.z), 0);
            store(rows, row + 4, Math.nextUp(upper.x), Math.nextUp(upper.y), Math.nextUp(upper.z), 0);
            rows[row + 8] = boundsOnly ? 1 : 0;
            if (boundsOnly) {
                boundsOnlyCount++;
                partCount = firstPart;
                dynamic.count = firstTriangle;
            } else {
                detailedCount++;
                if (hasDynamic) {
                    long buildStart = System.nanoTime();
                    var root = dynamic.finish(firstTriangle);
                    geometryNanos += System.nanoTime() - buildStart;
                    rows[row + 9] = root.left();
                    rows[row + 10] = root.right();
                }
                rows[row + 11] = hasDynamic ? 1 : 0;
                rows[row + 12] = firstPart;
                rows[row + 13] = partCount;
            }
        }
        if (mergedBounds != null) {
            journal.add(0, mergedBounds, false);
            int row = ++actorCount * INTS_PER_ROW;
            Arrays.fill(rows, row, row + INTS_PER_ROW, 0);
            storeBounds(row, mergedBounds);
            rows[row + 8] = 1;
        }
        long buildStart = System.nanoTime();
        if (!index.prepare(rows, actorCount)) overflow = true;
        geometryNanos += System.nanoTime() - buildStart;
        index.writeHeader(rows, actorCount, partCount, overflow);
        int anchorWord = RendererContract.SCENE_ACTOR_ANCHOR_TEXEL * 4;
        rows[anchorWord] = anchor.getX();
        rows[anchorWord + 1] = anchor.getY();
        rows[anchorWord + 2] = anchor.getZ();
        rows[anchorWord + 3] = anchorEpoch;
        meshRows.prepare(rows, actorCount + 1);
        partRows.prepare(parts, partCount);
        journal.prepare(journalComplete && !overflow, camera.pos);
        if (identities.exhausted()) {
            identities.clear();
            journal.reset();
            return false;
        }
        return true;
    }

    private void updateAnchor(CameraRenderState camera) {
        int radius = RendererContract.SCENE_ACTOR_ANCHOR_RADIUS;
        var cell = BlockPos.containing(camera.pos);
        if (anchor == null || Math.abs(cell.getX() - anchor.getX()) > radius
                || Math.abs(cell.getY() - anchor.getY()) > radius || Math.abs(cell.getZ() - anchor.getZ()) > radius) {
            anchor = cell;
            if (++anchorEpoch == 0) anchorEpoch = 1;
            index.reset();
        }
        cameraOffset.set((float) (camera.pos.x - anchor.getX()), (float) (camera.pos.y - anchor.getY()),
            (float) (camera.pos.z - anchor.getZ()));
    }

    private void storeBounds(int row, ActorChangeJournal.Bounds bounds) {
        store(rows, row, Math.nextDown((float) (bounds.minX() - anchor.getX())),
            Math.nextDown((float) (bounds.minY() - anchor.getY())), Math.nextDown((float) (bounds.minZ() - anchor.getZ())), 0);
        store(rows, row + 4, Math.nextUp((float) (bounds.maxX() - anchor.getX())),
            Math.nextUp((float) (bounds.maxY() - anchor.getY())), Math.nextUp((float) (bounds.maxZ() - anchor.getZ())), 0);
    }

    private void discardActor(int firstTriangle, int firstPart, int historyMark) {
        dynamic.count = firstTriangle;
        partCount = firstPart;
        history.rewind(historyMark);
    }

    private static boolean visibleToViewer(Minecraft client, Entity entity) {
        if (client.player == null) return false;
        if (entity instanceof Player player && ClientAudienceState.isObserving(player.getUUID())) {
            return ClientAudienceState.inObservedMatch() && ClientAudienceState.isOrdinaryObserver(player.getUUID());
        }
        if (entity.isSpectator()) return false;
        if (!entity.isInvisibleTo(client.player)) return true;
        // Invisible actors draw only their equipment; ones with none would only crowd the candidate budget.
        if (!(entity instanceof LivingEntity living)) return true;
        for (var slot : EquipmentSlot.values()) {
            if (!living.getItemBySlot(slot).isEmpty()) return true;
        }
        return false;
    }

    boolean publish(Minecraft client, CameraRenderState camera, int extent, int epoch, boolean includeExterior,
            SceneCaptureBudget budget) {
        try {
            long phase = budget.startPhase();
            boolean captured = capture(client, camera, extent, epoch, includeExterior, budget);
            budget.endPhase(SceneCaptureBudget.Phase.ACTOR_CAPTURE, phase);
            if (captured) {
                phase = budget.startPhase();
                try (var unpack = new OpticalPixelUnpack()) {
                    return upload(budget);
                } finally {
                    budget.endPhase(SceneCaptureBudget.Phase.ACTOR_UPLOAD, phase);
                }
            }
        } catch (RuntimeException failure) {
            reset();
            if (!publicationFailureLogged) {
                LogUtils.getLogger().warn("Unable to publish Veiled's actor scene", failure);
                publicationFailureLogged = true;
            }
        }
        return false;
    }

    boolean upload(SceneCaptureBudget budget) {
        long bytes = meshRows.uploadBytes() + partRows.uploadBytes()
            + dynamic.uploadBytes() + rigid.geometry.uploadBytes() + index.uploadBytes() + journal.uploadBytes();
        if (!budget.reserveTransfer(bytes)) {
            deferred = overflow = true;
            return false;
        }
        boolean uploaded = GL45C.glGetError() == GL45C.GL_NO_ERROR && uploadRows();
        budget.actorUpload(bytes, uploaded);
        if (!uploaded) {
            reset();
            return false;
        }

        index.commit();
        meshRows.commit(rows, actorCount + 1);
        partRows.commit(parts, partCount);
        history.commit();
        journal.commit();
        for (var entity : captured) lastPublication.put(entity, captureFrame);
        return true;
    }

    private boolean uploadRows() {
        dynamic.upload(mesh, 0, TRIANGLE_START);
        rigid.geometry.upload(mesh, RendererContract.SCENE_ACTOR_RIGID_COLUMN, 0);
        partRows.upload(mesh, RendererContract.SCENE_ACTOR_PART_COLUMN, parts);
        index.upload(mesh);
        journal.upload(mesh);
        meshRows.upload(mesh, 0, rows);
        return GL45C.glGetError() == GL45C.GL_NO_ERROR;
    }

    void recordTimings(ShaderGpuTimings timings) {
        timings.recordCpu("actor candidate planning", planningNanos, "entities checked", examinedActors);
        timings.recordCpu("actor extraction", extractionNanos, "actors started", actorStarts);
        timings.recordCpu("actor geometry", Math.max(0, geometryNanos - atlas.copyNanos()), "triangle rows", dynamic.count);
        timings.recordCpu("actor atlas copy", atlas.copyNanos(), "texels copied", atlas.copiedPixels());
    }

    String captureStatus() {
        return " actors=" + actorStarts + " envelopes=" + boundsOnlyCount
            + " deferred=" + deferred + " unbounded=" + overflow
            + journal.captureStatus();
    }

    private void capture(Minecraft client, SubmitNode node) {
        switch (node) {
            case ModelFeatureRenderer.Submit<?> model -> captureModel(model);
            case ItemFeatureRenderer.Submit item -> captureItem(item);
            case BlockModelFeatureRenderer.Submit block -> {
                appearanceKnown = false;
                captureBlock(block);
            }
            case CustomFeatureRenderer.Submit custom -> {
                appearanceKnown = false;
                if (vertices.begin(custom.renderType(), null, boundsOnly)) {
                    custom.customGeometryRenderer().render(custom.pose(), vertices);
                    boundsOnly = vertices.end();
                }
            }
            case MovingBlockFeatureRenderer.Submit moving -> {
                boundsOnly = true;
                unsupported |= !envelopes.movingBlock(client, moving, lower, upper);
            }
            case FlameFeatureRenderer.Submit flame -> {
                boundsOnly = true;
                unsupported |= !envelopes.flame(flame, lower, upper);
            }
            case LeashFeatureRenderer.Submit leash -> {
                boundsOnly = true;
                unsupported |= !envelopes.leash(leash, lower, upper);
            }
            case ShadowFeatureRenderer.Submit ignored -> {}
            default -> appearanceKnown = false;
        }
    }

    private <S> void captureModel(ModelFeatureRenderer.Submit<S> submit) {
        if (submit.renderType().isOutline()) return;
        modelPose.last().set(submit.pose());
        var model = submit.model();
        model.setupAnim(submit.state());
        var mapping = submit.uvMapping();
        if (submit.renderType().primitiveTopology() == PrimitiveTopology.QUADS
                && submit.sheetedDecalPose() == null && (mapping == null || mapping instanceof TextureAtlasSprite)) {
            var sprite = (TextureAtlasSprite) mapping;
            var texture = boundsOnly ? null : atlas.region(submit.renderType(), sprite);
            capturePart(model.root(), submit, texture, sprite != null);
            return;
        }

        appearanceKnown = false;
        if (!vertices.begin(submit.renderType(), null, boundsOnly)) return;
        VertexConsumer consumer = submit.uvMapping() == null ? vertices : submit.uvMapping().wrap(vertices);
        model.renderToBuffer(modelPose, consumer, submit.lightCoords(), submit.overlayCoords(), submit.tintedColor());
        boundsOnly = vertices.end();
    }

    private <S> void capturePart(ModelPart part, ModelFeatureRenderer.Submit<S> submit, Position texture,
            boolean spriteMapped) {
        if (!part.visible) return;
        var geometry = (SceneModelPartAccess) (Object) part;
        modelPose.pushPose();
        part.translateAndRotate(modelPose);
        if (!part.skipDraw && !part.isEmpty()) {
            var cubes = geometry.veiled$cubes();
            var asset = rigid.part(part, cubes, !boundsOnly && partCount < PART_CAPACITY);
            if (asset != null) recordAppearance(part, submit.renderType(), texture, submit.tintedColor(), submit.overlayCoords(), 0);
            else appearanceKnown = false;
            if (asset == null || !place(asset, modelPose.last().pose(), submit.renderType(), texture, spriteMapped,
                    submit.tintedColor(), submit.lightCoords(), 0)) {
                var sprite = (TextureAtlasSprite) submit.uvMapping();
                if (vertices.begin(submit.renderType(), sprite, boundsOnly)) {
                    VertexConsumer consumer = sprite == null ? vertices : sprite.wrap(vertices);
                    for (var cube : cubes) {
                        cube.compile(modelPose.last(), consumer, submit.lightCoords(), submit.overlayCoords(), submit.tintedColor());
                    }
                    boundsOnly = vertices.end();
                }
            }
        }
        for (var child : geometry.veiled$children().values()) {
            capturePart(child, submit, texture, spriteMapped);
        }
        modelPose.popPose();
    }

    private void captureItem(ItemFeatureRenderer.Submit submit) {
        int itemMaterial = itemMaterial(submit);
        quadInstance.setLightCoords(submit.lightCoords());
        quadInstance.setOverlayCoords(submit.overlayCoords());
        for (var quad : submit.quads()) {
            var material = quad.materialInfo();
            var type = material.itemRenderType();
            int tint = material.tintIndex();
            int color = tint >= 0 && tint < submit.tintLayers().length ? submit.tintLayers()[tint] : -1;
            int emission = material.lightEmission();
            var asset = rigid.quad(quad, !boundsOnly && partCount < PART_CAPACITY);
            var texture = asset == null || boundsOnly ? null : atlas.region(type, material.sprite());
            int flags = ActorSurface.material(texture, itemMaterial, emission);
            recordAppearance(quad, type, texture, color, submit.overlayCoords(), flags);
            if (asset == null || !place(asset, submit.pose().pose(), type, texture, false, color,
                    LightCoordsUtil.lightCoordsWithEmission(submit.lightCoords(), emission),
                    flags)) {
                captureQuad(quad, type, submit.pose(), submit.tintLayers(), -1, itemMaterial);
            }
        }
    }

    private static int itemMaterial(ItemFeatureRenderer.Submit submit) {
        if (!((Object) submit instanceof ModelStorage stored)) return 0;
        var state = CapturedRenderingState.INSTANCE;
        int entity = state.getCurrentRenderedEntity();
        int blockEntity = state.getCurrentRenderedBlockEntity();
        int item = state.getCurrentRenderedItem();
        try {
            stored.iris$set();
            return state.getCurrentRenderedItem();
        } finally {
            state.setCurrentRenderedItem(item);
            state.setCurrentEntity(entity);
            state.setCurrentBlockEntity(blockEntity);
        }
    }

    private boolean place(Asset asset, Matrix4fc pose, RenderType type, Position texture, boolean spriteMapped,
            int color, int light, int materialFlags) {
        var extent = asset.root.bounds();
        pose.transformAab(extent.minX(), extent.minY(), extent.minZ(), extent.maxX(), extent.maxY(), extent.maxZ(),
            partLower, partUpper);
        if (!partLower.isFinite() || !partUpper.isFinite()) {
            unsupported = true;
            return true;
        }
        lower.min(partLower);
        upper.max(partUpper);
        if (boundsOnly) return true;
        if (partCount == PART_CAPACITY) return false;
        float determinant = pose.determinant3x3();
        if (determinant == 0 || !anchoredPose.set(pose)
                .translateLocal(actorOffset).invertAffine(inverse).isFinite()) return false;

        rigid.used(asset);
        history.part(pose, light, asset.root.left(), asset.root.right());
        partLower.add(actorOffset);
        partUpper.add(actorOffset);
        int offset = partCount++ * PART_STRIDE;
        store(parts, offset, Math.nextDown(partLower.x), Math.nextDown(partLower.y), Math.nextDown(partLower.z),
            asset.root.left());
        store(parts, offset + 4, Math.nextUp(partUpper.x), Math.nextUp(partUpper.y), Math.nextUp(partUpper.z),
            asset.root.right());
        store(parts, offset + 8, inverse.m00(), inverse.m10(), inverse.m20(), Float.floatToRawIntBits(inverse.m30()));
        store(parts, offset + 12, inverse.m01(), inverse.m11(), inverse.m21(), Float.floatToRawIntBits(inverse.m31()));
        store(parts, offset + 16, inverse.m02(), inverse.m12(), inverse.m22(), Float.floatToRawIntBits(inverse.m32()));
        if (texture != null) {
            int minX = texture.min() & 65535, minY = texture.min() >>> 16;
            int width = spriteMapped ? (texture.max() & 65535) - minX + 1 : texture.width();
            int height = spriteMapped ? (texture.max() >>> 16) - minY + 1 : texture.height();
            store(parts, offset + 20, width, height, spriteMapped ? minX : texture.offsetX(),
                Float.floatToRawIntBits(spriteMapped ? minY : texture.offsetY()));
            parts[offset + 26] = texture.min();
            parts[offset + 27] = texture.max();
        }
        parts[offset + 24] = ActorSurface.flags(type, texture) | materialFlags;
        parts[offset + 25] = Float.floatToRawIntBits(ActorSurface.alphaThreshold(type));
        parts[offset + 28] = color;
        parts[offset + 29] = light;
        parts[offset + 30] = determinant < 0 ? 1 : 0;
        parts[offset + 31] = 0;
        return true;
    }

    private void captureBlock(BlockModelFeatureRenderer.Submit submit) {
        quadInstance.setLightCoords(submit.lightCoords());
        quadInstance.setOverlayCoords(submit.overlayCoords());
        for (var part : submit.modelParts()) {
            for (var direction : Direction.values()) {
                for (var quad : part.getQuads(direction)) {
                    captureQuad(quad, submit.renderType(), submit.pose(), submit.tintLayers(), submit.tintColor(), 0);
                }
            }
            for (var quad : part.getQuads(null)) {
                captureQuad(quad, submit.renderType(), submit.pose(), submit.tintLayers(), submit.tintColor(), 0);
            }
        }
    }

    private void captureQuad(BakedQuad quad, RenderType type, PoseStack.Pose pose, int[] tints, int baseColor, int itemMaterial) {
        if (!vertices.begin(type, quad.materialInfo().sprite(), boundsOnly)) return;
        vertices.material(itemMaterial, quad.materialInfo().lightEmission());
        int tint = quad.materialInfo().tintIndex();
        quadInstance.setColor(tint >= 0 && tint < tints.length ? ARGB.multiply(baseColor, tints[tint]) : baseColor);
        vertices.putBakedQuad(pose, quad, quadInstance);
        boundsOnly = vertices.end();
    }

    private record Appearance(Object geometry, RenderType type, ActorAtlas.ContentStamp texture, int tint, int overlay, int flags) {}

    private void recordAppearance(Object geometry, RenderType type, Position texture, int tint, int overlay, int flags) {
        if (boundsOnly || !appearanceKnown) return;
        if (texture == null || texture.content() == null || appearance.size() == PART_CAPACITY) {
            appearanceKnown = false;
        } else {
            appearance.add(new Appearance(geometry, type, texture.content(), tint, overlay, flags));
        }
    }
}
