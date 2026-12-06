package net.methanium.veiled.client.atmosphere.scene;

import static net.methanium.veiled.client.atmosphere.scene.SceneActorGeometry.store;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import java.util.ArrayList;
import java.util.Arrays;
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
    private final Matrix4f cameraRelativePose = new Matrix4f();
    private final Vector3f cameraOffset = new Vector3f();
    private final Vector3f partLower = new Vector3f(), partUpper = new Vector3f();
    private final SubmitNodeStorage storage = new SubmitNodeStorage();
    private PoseStack modelPose = new PoseStack();
    private final QuadInstance quadInstance = new QuadInstance();
    private final Vertices vertices = new Vertices();
    private final Vector3f lower = new Vector3f(), upper = new Vector3f();
    private int actorCount, detailedCount, partCount;
    private boolean boundsOnly, unsupported, overflow;
    private int actorStarts, boundsOnlyCount;
    private boolean deferred;
    private long extractionNanos, geometryNanos;
    private long planningNanos;
    private int examinedActors;

    private SceneActorMeshes(int mesh, ActorAtlas atlas) {
        this.mesh = mesh;
        this.atlas = atlas;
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
    }

    boolean capture(Minecraft client, CameraRenderState camera, int extent, int resourceEpoch,
            boolean includeExterior, SceneCaptureBudget budget) {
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
        var plan = ActorCandidatePlanner.plan(level.entitiesForRendering(), entity -> visibleToViewer(client, entity),
            camera.pos, radius, SceneCaptureBudget.ACTOR_START_LIMIT, budget);
        planningNanos = System.nanoTime() - startPlanning;
        examinedActors = plan.examined();
        if (!plan.complete()) deferred = overflow = true;
        for (var candidate : plan.candidates()) {
            var entity = candidate.entity();
            if (entity.isRemoved() || !visibleToViewer(client, entity)) continue;
            if (!budget.tryStartActor()) {
                deferred = overflow = true;
                break;
            }
            actorStarts++;

            int firstTriangle = dynamic.count;
            int firstPart = partCount;
            int historyMark = history.beginActor();
            // Bounds-only envelopes, such as invisible actors' equipment, do not use the detailed quota.
            boundsOnly = !candidate.near() || detailedCount >= RendererContract.SCENE_ACTOR_LIMIT
                || actorCount == RendererContract.SCENE_ACTOR_BOUNDS - 1;
            unsupported = false;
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
                cameraOffset.set((float) (state.x - camera.pos.x), (float) (state.y - camera.pos.y),
                    (float) (state.z - camera.pos.z));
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

            if (unsupported || !cameraOffset.isFinite()) {
                overflow = true;
                discardActor(firstTriangle, firstPart, historyMark);
                continue;
            }

            boolean hasDynamic = dynamic.count > firstTriangle;
            boolean outside = lower.x + cameraOffset.x > radius || upper.x + cameraOffset.x < -radius
                    || lower.y + cameraOffset.y > radius || upper.y + cameraOffset.y < -radius
                    || lower.z + cameraOffset.z > radius || upper.z + cameraOffset.z < -radius;
            if (!lower.isFinite() || !upper.isFinite() || outside && !includeExterior
                    || !boundsOnly && !hasDynamic && partCount == firstPart) {
                discardActor(firstTriangle, firstPart, historyMark);
                continue;
            }
            var worldBounds = new ActorChangeJournal.Bounds(
                Math.nextDown(state.x + lower.x), Math.nextDown(state.y + lower.y), Math.nextDown(state.z + lower.z),
                Math.nextUp(state.x + upper.x), Math.nextUp(state.y + upper.y), Math.nextUp(state.z + upper.z));
            if (outside) boundsOnly = true;
            if (actorCount == RendererContract.SCENE_ACTOR_BOUNDS - 1) {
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
            lower.add(cameraOffset);
            upper.add(cameraOffset);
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
            store(rows, row, Math.nextDown((float) (mergedBounds.minX() - camera.pos.x)),
                Math.nextDown((float) (mergedBounds.minY() - camera.pos.y)), Math.nextDown((float) (mergedBounds.minZ() - camera.pos.z)), 0);
            store(rows, row + 4, Math.nextUp((float) (mergedBounds.maxX() - camera.pos.x)),
                Math.nextUp((float) (mergedBounds.maxY() - camera.pos.y)), Math.nextUp((float) (mergedBounds.maxZ() - camera.pos.z)), 0);
            rows[row + 8] = 1;
        }
        long buildStart = System.nanoTime();
        if (!index.build(rows, actorCount)) overflow = true;
        geometryNanos += System.nanoTime() - buildStart;
        index.writeHeader(rows, actorCount, partCount, overflow);
        journal.prepare(journalComplete && !overflow, camera.pos);
        return !identities.exhausted();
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

    boolean upload(SceneCaptureBudget budget) {
        long bytes = ((long) INTS_PER_ROW * (actorCount + 1) + (long) PART_STRIDE * partCount) * Integer.BYTES
            + dynamic.uploadBytes() + rigid.geometry.uploadBytes() + index.uploadBytes() + journal.uploadBytes();
        if (!budget.reserveTransfer(bytes)) {
            deferred = overflow = true;
            return false;
        }
        if (GL45C.glGetError() != GL45C.GL_NO_ERROR || !uploadRows()) {
            reset();
            return false;
        }

        history.commit();
        journal.commit();
        return true;
    }

    private boolean uploadRows() {
        dynamic.upload(mesh, 0, TRIANGLE_START);
        rigid.geometry.upload(mesh, RendererContract.SCENE_ACTOR_RIGID_COLUMN, 0);
        if (partCount > 0) {
            GL45C.glTextureSubImage2D(mesh, 0, RendererContract.SCENE_ACTOR_PART_COLUMN, 0, PART_WIDTH, partCount,
                GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT, parts);
        }
        index.upload(mesh);
        journal.upload(mesh);
        GL45C.glTextureSubImage2D(mesh, 0, 0, 0, WIDTH, actorCount + 1,
            GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT, rows);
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
                if (vertices.begin(custom.renderType(), null)) {
                    custom.customGeometryRenderer().render(custom.pose(), vertices);
                    vertices.end();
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
        if (!vertices.begin(submit.renderType(), null)) return;
        VertexConsumer consumer = submit.uvMapping() == null ? vertices : submit.uvMapping().wrap(vertices);
        model.renderToBuffer(modelPose, consumer, submit.lightCoords(), submit.overlayCoords(), submit.tintedColor());
        vertices.end();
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
                if (vertices.begin(submit.renderType(), sprite)) {
                    VertexConsumer consumer = sprite == null ? vertices : sprite.wrap(vertices);
                    for (var cube : cubes) {
                        cube.compile(modelPose.last(), consumer, submit.lightCoords(), submit.overlayCoords(), submit.tintedColor());
                    }
                    vertices.end();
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
        if (determinant == 0 || !cameraRelativePose.set(pose)
                .translateLocal(cameraOffset).invertAffine(inverse).isFinite()) return false;

        rigid.used(asset);
        history.part(pose, light, asset.root.left(), asset.root.right());
        partLower.add(cameraOffset);
        partUpper.add(cameraOffset);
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
        if (!vertices.begin(type, quad.materialInfo().sprite())) return;
        vertices.flags |= ActorSurface.material(vertices.texture, itemMaterial, quad.materialInfo().lightEmission());
        int tint = quad.materialInfo().tintIndex();
        quadInstance.setColor(tint >= 0 && tint < tints.length ? ARGB.multiply(baseColor, tints[tint]) : baseColor);
        vertices.putBakedQuad(pose, quad, quadInstance);
        vertices.end();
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

    private final class Vertices implements VertexConsumer {
        private final float[] x = new float[4], y = new float[4], z = new float[4];
        private final float[] u = new float[4], v = new float[4];
        private final int[] color = new int[4], light = new int[4];
        private final Vector3f position = new Vector3f();
        private int index, size, flags;
        private float alphaThreshold;
        private Position texture;

        boolean begin(RenderType type, TextureAtlasSprite sprite) {
            if (type.isOutline()) return false;
            var topology = type.primitiveTopology();
            if (topology != PrimitiveTopology.QUADS && topology != PrimitiveTopology.TRIANGLES) {
                unsupported = true;
                return false;
            }
            index = -1;
            size = topology.primitiveLength;
            texture = boundsOnly ? null : atlas.region(type, sprite);
            flags = ActorSurface.flags(type, texture);
            alphaThreshold = ActorSurface.alphaThreshold(type);
            return true;
        }

        void end() {
            if (index + 1 == size) flush();
            else if (index >= 0) unsupported = true;
            index = -1;
        }

        private void flush() {
            triangle(0, 1, 2);
            if (size == 4) triangle(2, 3, 0);
        }

        private void triangle(int a, int b, int c) {
            if (boundsOnly) return;
            if (dynamic.count == SceneActorGeometry.CAPACITY) {
                boundsOnly = true;
                return;
            }
            int offset = dynamic.append(x[a] + cameraOffset.x, y[a] + cameraOffset.y, z[a] + cameraOffset.z,
                x[b] + cameraOffset.x, y[b] + cameraOffset.y, z[b] + cameraOffset.z,
                x[c] + cameraOffset.x, y[c] + cameraOffset.y, z[c] + cameraOffset.z);
            vertex(offset, a);
            vertex(offset + 8, b);
            vertex(offset + 16, c);
            dynamic.rows[offset + 24] = flags;
            dynamic.rows[offset + 25] = Float.floatToRawIntBits(alphaThreshold);
            dynamic.rows[offset + 26] = texture == null ? 0 : texture.min();
            dynamic.rows[offset + 27] = texture == null ? 0 : texture.max();
        }

        private void vertex(int offset, int vertex) {
            float s = texture == null ? 0 : u[vertex] * texture.width() + texture.offsetX();
            float t = texture == null ? 0 : v[vertex] * texture.height() + texture.offsetY();
            store(dynamic.rows, offset, x[vertex] + cameraOffset.x, y[vertex] + cameraOffset.y,
                z[vertex] + cameraOffset.z, Float.floatToRawIntBits(s));
            dynamic.rows[offset + 4] = Float.floatToRawIntBits(t);
            dynamic.rows[offset + 5] = color[vertex];
            dynamic.rows[offset + 6] = light[vertex];
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) unsupported = true;
            if (++index == size) {
                flush();
                index = 0;
            }
            this.x[index] = x;
            this.y[index] = y;
            this.z[index] = z;
            u[index] = v[index] = 0;
            color[index] = -1;
            light[index] = 0;
            position.set(x, y, z);
            lower.min(position);
            upper.max(position);
            return this;
        }

        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return setColor(ARGB.color(a, r, g, b)); }
        @Override public VertexConsumer setColor(int color) { this.color[index] = color; return this; }
        @Override public VertexConsumer setUv(float u, float v) { this.u[index] = u; this.v[index] = v; return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { light[index] = (u & 65535) | v << 16; return this; }
        @Override public VertexConsumer setUv3(float u, float v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        @Override public VertexConsumer setLineWidth(float width) { return this; }
    }
}
