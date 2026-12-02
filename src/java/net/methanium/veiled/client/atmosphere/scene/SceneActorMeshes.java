package net.methanium.veiled.client.atmosphere.scene;

import static net.methanium.veiled.client.atmosphere.scene.SceneActorGeometry.store;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.opengl.GlTextureView;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.irisshaders.iris.mixinterface.ModelStorage;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.reflection.ReflectionControlAtlas;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.mixin.client.atmosphere.SceneModelPartAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.BlockModelFeatureRenderer;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.feature.FlameFeatureRenderer;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.feature.LeashFeatureRenderer;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.feature.MovingBlockFeatureRenderer;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL45C;

final class SceneActorMeshes {
    private static final int WIDTH = SceneActorGeometry.WIDTH;
    private static final int TRIANGLE_START = 1 + RendererContract.SCENE_ACTOR_BOUNDS;
    private static final int HEIGHT = TRIANGLE_START + SceneActorGeometry.CAPACITY;
    private static final int ATLAS_SIZE = RendererContract.SCENE_ACTOR_ATLAS_SIZE;
    private static final int INTS_PER_ROW = SceneActorGeometry.STRIDE;
    private static final int PART_WIDTH = RendererContract.SCENE_ACTOR_RIGID_ROW_WIDTH;
    private static final int PART_STRIDE = PART_WIDTH * 4;
    private static final int PART_CAPACITY = RendererContract.SCENE_ACTOR_PARTS;

    private final int mesh, atlas;
    private final int[] rows = new int[INTS_PER_ROW * TRIANGLE_START];
    private final int[] parts = new int[PART_STRIDE * PART_CAPACITY];
    private final SceneActorGeometry dynamic = new SceneActorGeometry();
    private final SceneActorGeometry rigid = new SceneActorGeometry();
    private final Map<Object, RigidAsset> assets = new IdentityHashMap<>();
    private final Matrix4f inverse = new Matrix4f();
    private final Vector3f partLower = new Vector3f(), partUpper = new Vector3f();
    private final SubmitNodeStorage storage = new SubmitNodeStorage();
    private PoseStack modelPose = new PoseStack();
    private final QuadInstance quadInstance = new QuadInstance();
    private final Vertices vertices = new Vertices();
    private final Map<RenderType, GlTextureView> textures = new IdentityHashMap<>();
    private final Map<TextureRegion, AtlasPosition> regions = new HashMap<>();
    private final Set<TextureRegion> refreshed = new HashSet<>();
    private final Vector3f lower = new Vector3f(), upper = new Vector3f();
    private int actorCount, partCount, atlasX, atlasY, shelfHeight, frame;
    private boolean boundsOnly, unsupported, overflow, atlasFull, geometryFull;

    private SceneActorMeshes(int mesh, int atlas) {
        this.mesh = mesh;
        this.atlas = atlas;
    }

    static SceneActorMeshes allocate() {
        int capacity = GL45C.glGetInteger(GL45C.GL_MAX_TEXTURE_SIZE);
        if (capacity < HEIGHT || capacity < ATLAS_SIZE) return null;
        int mesh = texture(2 * WIDTH + PART_WIDTH, HEIGHT, GL45C.GL_RGBA32UI);
        int atlas = texture(ATLAS_SIZE, ATLAS_SIZE, GL45C.GL_RGBA8);
        if (mesh != 0 && atlas != 0) return new SceneActorMeshes(mesh, atlas);
        GL45C.glDeleteTextures(mesh);
        GL45C.glDeleteTextures(atlas);
        return null;
    }

    private static int texture(int width, int height, int format) {
        int texture = GL45C.glCreateTextures(GL45C.GL_TEXTURE_2D);
        if (texture == 0) return 0;
        GL45C.glTextureStorage2D(texture, 1, format, width, height);
        GL45C.glTextureParameteri(texture, GL45C.GL_TEXTURE_MIN_FILTER, GL45C.GL_NEAREST);
        GL45C.glTextureParameteri(texture, GL45C.GL_TEXTURE_MAG_FILTER, GL45C.GL_NEAREST);
        if (GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_INTERNAL_FORMAT) == format) return texture;
        GL45C.glDeleteTextures(texture);
        return 0;
    }

    int mesh() { return mesh; }
    int atlas() { return atlas; }

    void close() {
        GL45C.glDeleteTextures(mesh);
        GL45C.glDeleteTextures(atlas);
    }

    void reset() {
        resetTextures();
        resetGeometry();
    }

    private void resetGeometry() {
        rigid.clear();
        assets.clear();
        geometryFull = false;
    }

    private void resetTextures() {
        atlasX = atlasY = shelfHeight = 0;
        atlasFull = false;
        regions.clear();
    }

    void capture(Minecraft client, CameraRenderState camera, int extent) {
        actorCount = partCount = 0;
        dynamic.clear();
        if (geometryFull && assets.values().stream().anyMatch(asset -> frame - asset.lastUsed >= 2)) {
            resetGeometry();
        }
        frame++;
        overflow = false;
        textures.clear();
        refreshed.clear();
        if (atlasFull) resetTextures();

        double radius = extent / 2.0 + 4.0;
        var level = client.level;
        var dispatcher = client.getEntityRenderDispatcher();
        for (var entity : level.entitiesForRendering()) {
            if (entity.isRemoved() || !visibleToViewer(client, entity)) continue;
            var bounds = entity.getBoundingBox();
            if (!bounds.intersects(camera.pos.x - radius, camera.pos.y - radius, camera.pos.z - radius,
                    camera.pos.x + radius, camera.pos.y + radius, camera.pos.z + radius)) continue;
            if (actorCount == RendererContract.SCENE_ACTOR_BOUNDS) {
                overflow = true;
                break;
            }

            int firstTriangle = dynamic.count;
            int firstPart = partCount;
            boundsOnly = actorCount >= RendererContract.SCENE_ACTOR_LIMIT;
            unsupported = false;
            lower.set(Float.POSITIVE_INFINITY);
            upper.set(Float.NEGATIVE_INFINITY);
            try {
                float partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(!level.tickRateManager().isEntityFrozen(entity));
                var state = dispatcher.extractEntity(entity, partialTick);
                if (state.isInvisible) continue;
                state.nameTag = null;
                state.scoreText = null;
                state.outlineColor = 0;
                dispatcher.submit(state, camera, state.x - camera.pos.x, state.y - camera.pos.y, state.z - camera.pos.z,
                    new PoseStack(), storage);
                storage.drainPhases(phase -> phase.sortInto((node, ordered) -> capture(node)));
            } catch (RuntimeException failure) {
                unsupported = true;
                storage.getSubmitsPerOrder().clear();
                modelPose = new PoseStack();
            }

            boolean hasDynamic = dynamic.count > firstTriangle;
            if (unsupported) {
                // A custom submission can extend beyond the entity's bounding box.
                overflow = true;
                break;
            }
            if (!lower.isFinite() || !upper.isFinite() || (!boundsOnly && !hasDynamic && partCount == firstPart)) continue;
            int row = ++actorCount * INTS_PER_ROW;
            store(rows, row, Math.nextDown(lower.x), Math.nextDown(lower.y), Math.nextDown(lower.z), 0);
            store(rows, row + 4, Math.nextUp(upper.x), Math.nextUp(upper.y), Math.nextUp(upper.z), 0);
            rows[row + 8] = boundsOnly ? 1 : 0;
            if (boundsOnly) {
                partCount = firstPart;
                dynamic.count = firstTriangle;
            } else {
                if (hasDynamic) {
                    var root = dynamic.finish(firstTriangle);
                    rows[row + 9] = root.left();
                    rows[row + 10] = root.right();
                }
                rows[row + 11] = hasDynamic ? 1 : 0;
                rows[row + 12] = firstPart;
                rows[row + 13] = partCount;
            }
        }
        rows[0] = actorCount;
        rows[1] = overflow ? 1 : 0;
        rows[2] = partCount;
    }

    private static boolean visibleToViewer(Minecraft client, Entity entity) {
        if (client.player == null) return false;
        if (entity instanceof Player player && ClientAudienceState.isObserving(player.getUUID())) {
            return ClientAudienceState.inObservedMatch() && ClientAudienceState.isOrdinaryObserver(player.getUUID());
        }
        return !entity.isSpectator() && !entity.isInvisibleTo(client.player);
    }

    void upload() {
        GL45C.glTextureSubImage2D(mesh, 0, 0, 0, WIDTH, actorCount + 1,
            GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT, rows);
        dynamic.upload(mesh, 0, TRIANGLE_START);
        rigid.upload(mesh, WIDTH, 0);
        if (partCount > 0) {
            GL45C.glTextureSubImage2D(mesh, 0, 2 * WIDTH, 0, PART_WIDTH, partCount,
                GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT, parts);
        }
    }

    private void capture(SubmitNode node) {
        switch (node) {
            case ModelFeatureRenderer.Submit<?> model -> captureModel(model);
            case ItemFeatureRenderer.Submit item -> captureItem(item);
            case BlockModelFeatureRenderer.Submit block -> captureBlock(block);
            case CustomFeatureRenderer.Submit custom -> {
                if (vertices.begin(custom.renderType(), null)) {
                    custom.customGeometryRenderer().render(custom.pose(), vertices);
                    vertices.end();
                }
            }
            case MovingBlockFeatureRenderer.Submit ignored -> unsupported = true;
            case FlameFeatureRenderer.Submit ignored -> unsupported = true;
            case LeashFeatureRenderer.Submit ignored -> unsupported = true;
            default -> {}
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
            var texture = boundsOnly ? null : textureRegion(submit.renderType(), sprite);
            capturePart(model.root(), submit, texture, sprite != null);
            return;
        }

        if (!vertices.begin(submit.renderType(), null)) return;
        VertexConsumer consumer = submit.uvMapping() == null ? vertices : submit.uvMapping().wrap(vertices);
        model.renderToBuffer(modelPose, consumer, submit.lightCoords(), submit.overlayCoords(), submit.tintedColor());
        vertices.end();
    }

    private <S> void capturePart(ModelPart part, ModelFeatureRenderer.Submit<S> submit, AtlasPosition texture,
            boolean spriteMapped) {
        if (!part.visible) return;
        var geometry = (SceneModelPartAccess) (Object) part;
        modelPose.pushPose();
        part.translateAndRotate(modelPose);
        if (!part.skipDraw && !part.isEmpty()) {
            var asset = assets.get(part);
            var cubes = geometry.veiled$cubes();
            if (asset == null && !boundsOnly && partCount < PART_CAPACITY) {
                asset = buildPart(part, cubes);
            }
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

    private RigidAsset buildPart(ModelPart part, List<ModelPart.Cube> cubes) {
        int triangleCount = 0;
        for (var cube : cubes) {
            if (cube.getClass() != ModelPart.Cube.class) return null;
            triangleCount += cube.polygons.length * 2;
        }
        if (triangleCount == 0 || !reserveGeometry(triangleCount)) return null;

        int first = rigid.count;
        for (var cube : cubes) {
            for (var polygon : cube.polygons) {
                var quad = polygon.vertices();
                modelTriangle(quad[0], quad[1], quad[2]);
                modelTriangle(quad[2], quad[3], quad[0]);
            }
        }
        var asset = new RigidAsset(rigid.finish(first));
        assets.put(part, asset);
        return asset;
    }

    private void modelTriangle(ModelPart.Vertex a, ModelPart.Vertex b, ModelPart.Vertex c) {
        int offset = rigid.append(a.worldX(), a.worldY(), a.worldZ(), b.worldX(), b.worldY(), b.worldZ(),
            c.worldX(), c.worldY(), c.worldZ());
        store(rigid.rows, offset, a.worldX(), a.worldY(), a.worldZ(), Float.floatToRawIntBits(a.u()));
        store(rigid.rows, offset + 8, b.worldX(), b.worldY(), b.worldZ(), Float.floatToRawIntBits(b.u()));
        store(rigid.rows, offset + 16, c.worldX(), c.worldY(), c.worldZ(), Float.floatToRawIntBits(c.u()));
        rigid.rows[offset + 4] = Float.floatToRawIntBits(a.v());
        rigid.rows[offset + 12] = Float.floatToRawIntBits(b.v());
        rigid.rows[offset + 20] = Float.floatToRawIntBits(c.v());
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
            var asset = assets.get(quad);
            if (asset == null && !boundsOnly && partCount < PART_CAPACITY && reserveGeometry(2)) {
                int first = rigid.count;
                itemTriangle(quad, 0, 1, 2);
                itemTriangle(quad, 2, 3, 0);
                asset = new RigidAsset(rigid.finish(first));
                assets.put(quad, asset);
            }
            var texture = asset == null || boundsOnly ? null : textureRegion(type, material.sprite());
            if (asset == null || !place(asset, submit.pose().pose(), type, texture, false, color,
                    LightCoordsUtil.lightCoordsWithEmission(submit.lightCoords(), emission),
                    quadFlags(texture, itemMaterial, emission))) {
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

    private void itemTriangle(BakedQuad quad, int a, int b, int c) {
        var pa = quad.position(a);
        var pb = quad.position(b);
        var pc = quad.position(c);
        int offset = rigid.append(pa.x(), pa.y(), pa.z(), pb.x(), pb.y(), pb.z(), pc.x(), pc.y(), pc.z());
        long uvA = quad.packedUV(a), uvB = quad.packedUV(b), uvC = quad.packedUV(c);
        store(rigid.rows, offset, pa.x(), pa.y(), pa.z(), Float.floatToRawIntBits(UVPair.unpackU(uvA)));
        store(rigid.rows, offset + 8, pb.x(), pb.y(), pb.z(), Float.floatToRawIntBits(UVPair.unpackU(uvB)));
        store(rigid.rows, offset + 16, pc.x(), pc.y(), pc.z(), Float.floatToRawIntBits(UVPair.unpackU(uvC)));
        rigid.rows[offset + 4] = Float.floatToRawIntBits(UVPair.unpackV(uvA));
        rigid.rows[offset + 12] = Float.floatToRawIntBits(UVPair.unpackV(uvB));
        rigid.rows[offset + 20] = Float.floatToRawIntBits(UVPair.unpackV(uvC));
    }

    private boolean reserveGeometry(int count) {
        if (count <= SceneActorGeometry.CAPACITY - rigid.count) return true;
        if (count <= SceneActorGeometry.CAPACITY) geometryFull = true;
        return false;
    }

    private boolean place(RigidAsset asset, Matrix4fc pose, RenderType type, AtlasPosition texture, boolean spriteMapped,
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
        if (determinant == 0 || !pose.invertAffine(inverse).isFinite()) return false;

        asset.lastUsed = frame;
        int offset = partCount++ * PART_STRIDE;
        store(parts, offset, Math.nextDown(partLower.x), Math.nextDown(partLower.y), Math.nextDown(partLower.z),
            asset.root.left());
        store(parts, offset + 4, Math.nextUp(partUpper.x), Math.nextUp(partUpper.y), Math.nextUp(partUpper.z),
            asset.root.right());
        store(parts, offset + 8, inverse.m00(), inverse.m10(), inverse.m20(), Float.floatToRawIntBits(inverse.m30()));
        store(parts, offset + 12, inverse.m01(), inverse.m11(), inverse.m21(), Float.floatToRawIntBits(inverse.m31()));
        store(parts, offset + 16, inverse.m02(), inverse.m12(), inverse.m22(), Float.floatToRawIntBits(inverse.m32()));
        if (texture != null) {
            int minX = texture.min & 65535, minY = texture.min >>> 16;
            int width = spriteMapped ? (texture.max & 65535) - minX + 1 : texture.width;
            int height = spriteMapped ? (texture.max >>> 16) - minY + 1 : texture.height;
            store(parts, offset + 20, width, height, spriteMapped ? minX : texture.offsetX,
                Float.floatToRawIntBits(spriteMapped ? minY : texture.offsetY));
            parts[offset + 26] = texture.min;
            parts[offset + 27] = texture.max;
        }
        parts[offset + 24] = surfaceFlags(type, texture) | materialFlags;
        parts[offset + 25] = Float.floatToRawIntBits(alphaThreshold(type));
        parts[offset + 28] = color;
        parts[offset + 29] = light;
        parts[offset + 30] = determinant < 0 ? 1 : 0;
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
        vertices.flags |= quadFlags(vertices.texture, itemMaterial, quad.materialInfo().lightEmission());
        int tint = quad.materialInfo().tintIndex();
        quadInstance.setColor(tint >= 0 && tint < tints.length ? ARGB.multiply(baseColor, tints[tint]) : baseColor);
        vertices.putBakedQuad(pose, quad, quadInstance);
        vertices.end();
    }

    private AtlasPosition textureRegion(RenderType type, TextureAtlasSprite sprite) {
        if (!textures.containsKey(type)) {
            GlTextureView view = null;
            for (var binding : type.prepare().textures()) {
                if (binding.name().equals("Sampler0") && binding.textureView() instanceof GlTextureView textureView) {
                    view = textureView;
                    break;
                }
            }
            textures.put(type, view);
        }

        var view = textures.get(type);
        if (view == null || view.isClosed()) return null;
        int mip = view.baseMipLevel();
        int width = view.texture().getWidth(mip), height = view.texture().getHeight(mip);
        int x = sprite == null ? 0 : Math.round(sprite.getU0() * width);
        int y = sprite == null ? 0 : Math.round(sprite.getV0() * height);
        int regionWidth = sprite == null ? width : Math.max(1, sprite.contents().width() >> mip);
        int regionHeight = sprite == null ? height : Math.max(1, sprite.contents().height() >> mip);
        var region = new TextureRegion(view.texture(), sprite, mip, x, y, regionWidth, regionHeight);
        AtlasPosition position = regions.get(region);
        boolean dynamic = sprite == null || sprite.contents().isAnimated();
        if (position != null) {
            if (dynamic && refreshed.add(region)) copyRegion(view, region, position);
            return position;
        }

        int format = GL45C.glGetTextureLevelParameteri(view.glId(), mip, GL45C.GL_TEXTURE_INTERNAL_FORMAT);
        if ((format == GL45C.GL_RGBA8 || format == GL45C.GL_SRGB8_ALPHA8)
                && x + regionWidth <= width && y + regionHeight <= height
                && regionWidth <= ATLAS_SIZE && regionHeight <= ATLAS_SIZE) {
            if (atlasX + regionWidth > ATLAS_SIZE) {
                atlasX = 0;
                atlasY += shelfHeight;
                shelfHeight = 0;
            }
            if (atlasY + regionHeight <= ATLAS_SIZE) {
                position = new AtlasPosition(width, height, atlasX - x, atlasY - y,
                    atlasX | atlasY << 16, (atlasX + regionWidth - 1) | (atlasY + regionHeight - 1) << 16,
                    ReflectionControlAtlas.controlSlot(sprite, view.texture()));
                copyRegion(view, region, position);
                regions.put(region, position);
                refreshed.add(region);
                atlasX += regionWidth;
                shelfHeight = Math.max(shelfHeight, regionHeight);
            } else {
                atlasFull = true;
            }
        }
        return position;
    }

    private void copyRegion(GlTextureView view, TextureRegion region, AtlasPosition position) {
        GL45C.glCopyImageSubData(view.glId(), GL45C.GL_TEXTURE_2D, region.level, region.x, region.y, 0,
            atlas, GL45C.GL_TEXTURE_2D, 0, region.x + position.offsetX, region.y + position.offsetY,
            0, region.width, region.height, 1);
    }

    private record TextureRegion(GpuTexture texture, TextureAtlasSprite sprite, int level, int x, int y, int width, int height) {}
    private record AtlasPosition(int width, int height, int offsetX, int offsetY, int min, int max, int controlSlot) {}

    private static final class RigidAsset {
        private final SceneActorGeometry.Root root;
        private int lastUsed;

        private RigidAsset(SceneActorGeometry.Root root) {
            this.root = root;
        }
    }

    private static int surfaceFlags(RenderType type, AtlasPosition texture) {
        int flags = (type.pipeline().isCull() ? 1 : 0) | (type.hasBlending() ? 2 : 0)
            | (texture == null ? 4 : 0);
        var targets = type.pipeline().getColorTargetStates();
        var target = targets.isEmpty() ? null : targets.getFirst();
        if (target != null) {
            var blend = target.blendFunction().orElse(null);
            if (blend != null && !blend.color().equals(BlendFunction.TRANSLUCENT.color())
                    && !blend.color().equals(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA.color())) flags |= 8;
        }
        return flags;
    }

    private static int quadFlags(AtlasPosition texture, int itemMaterial, int emission) {
        int flags = (emission & 15) << 4;
        if (texture == null || texture.controlSlot < 0 || itemMaterial <= 0 || itemMaterial > RendererContract.SCENE_ID_MASK) {
            return flags;
        }
        return flags | (texture.controlSlot + 1) << 8 | itemMaterial << 16;
    }

    private static float alphaThreshold(RenderType type) {
        return Float.parseFloat(type.pipeline().getShaderDefines().values().getOrDefault("ALPHA_CUTOUT", "0"));
    }

    private final class Vertices implements VertexConsumer {
        private final float[] x = new float[4], y = new float[4], z = new float[4];
        private final float[] u = new float[4], v = new float[4];
        private final int[] color = new int[4], light = new int[4];
        private final Vector3f position = new Vector3f();
        private int index, size, flags;
        private float alphaThreshold;
        private AtlasPosition texture;

        boolean begin(RenderType type, TextureAtlasSprite sprite) {
            if (type.isOutline()) return false;
            var topology = type.primitiveTopology();
            if (topology != PrimitiveTopology.QUADS && topology != PrimitiveTopology.TRIANGLES) {
                unsupported = true;
                return false;
            }
            index = -1;
            size = topology.primitiveLength;
            texture = boundsOnly ? null : textureRegion(type, sprite);
            flags = surfaceFlags(type, texture);
            alphaThreshold = alphaThreshold(type);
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
            int offset = dynamic.append(x[a], y[a], z[a], x[b], y[b], z[b], x[c], y[c], z[c]);
            vertex(offset, a);
            vertex(offset + 8, b);
            vertex(offset + 16, c);
            dynamic.rows[offset + 24] = flags;
            dynamic.rows[offset + 25] = Float.floatToRawIntBits(alphaThreshold);
            dynamic.rows[offset + 26] = texture == null ? 0 : texture.min;
            dynamic.rows[offset + 27] = texture == null ? 0 : texture.max;
        }

        private void vertex(int offset, int vertex) {
            float s = texture == null ? 0 : u[vertex] * texture.width + texture.offsetX;
            float t = texture == null ? 0 : v[vertex] * texture.height + texture.offsetY;
            store(dynamic.rows, offset, x[vertex], y[vertex], z[vertex], Float.floatToRawIntBits(s));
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
