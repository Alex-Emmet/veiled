package net.methanium.veiled.client.atmosphere.scene;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.opengl.GlTextureView;
import it.unimi.dsi.fastutil.ints.IntArrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.minecraft.client.Minecraft;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL45C;

final class SceneActorMeshes {
    private static final int WIDTH = RendererContract.SCENE_ACTOR_ROW_WIDTH;
    private static final int HEIGHT = 1 + RendererContract.SCENE_ACTOR_BOUNDS + RendererContract.SCENE_ACTOR_TRIANGLES;
    private static final int ATLAS_SIZE = RendererContract.SCENE_ACTOR_ATLAS_SIZE;
    private static final int TRIANGLE_START = 1 + RendererContract.SCENE_ACTOR_BOUNDS;
    private static final int INTS_PER_ROW = WIDTH * 4;
    private static final int NODE_WORDS = RendererContract.SCENE_ACTOR_NODE_WORDS;
    private static final int LEAF_TRIANGLES = 16;

    private static final int TRIANGLES = RendererContract.SCENE_ACTOR_TRIANGLES;

    private final int mesh, atlas;
    private final int[] rows = new int[INTS_PER_ROW * HEIGHT];
    private final int[] triangleOrder = new int[TRIANGLES];
    private final float[] triangleBounds = new float[TRIANGLES * 6];
    private final int[] triangleReorder = new int[TRIANGLES * INTS_PER_ROW];

    // Every non-root leaf covers at least eight triangles, leaving at most two node words per triangle.
    private final int[] tree = new int[TRIANGLES * 2];
    private final SubmitNodeStorage storage = new SubmitNodeStorage();
    private final PoseStack modelPose = new PoseStack();
    private final QuadInstance quadInstance = new QuadInstance();
    private final Vertices vertices = new Vertices();
    private final Map<RenderType, GlTextureView> textures = new IdentityHashMap<>();
    private final Map<TextureRegion, AtlasPosition> regions = new HashMap<>();
    private final Set<TextureRegion> refreshed = new HashSet<>();
    private final Vector3f lower = new Vector3f(), upper = new Vector3f();
    private int actorCount, triangleCount, nodeCount, atlasX, atlasY, shelfHeight;
    private boolean boundsOnly, unsupported, overflow, atlasFull;

    private SceneActorMeshes(int mesh, int atlas) {
        this.mesh = mesh;
        this.atlas = atlas;
    }

    static SceneActorMeshes allocate() {
        int capacity = GL45C.glGetInteger(GL45C.GL_MAX_TEXTURE_SIZE);
        if (capacity < HEIGHT || capacity < ATLAS_SIZE) return null;
        int mesh = texture(WIDTH, HEIGHT, GL45C.GL_RGBA32UI);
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

    void resetTextures() {
        atlasX = atlasY = shelfHeight = 0;
        atlasFull = false;
        regions.clear();
    }

    void capture(Minecraft client, CameraRenderState camera, int extent) {
        actorCount = triangleCount = nodeCount = 0;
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

            int first = triangleCount;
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
            }

            int count = triangleCount - first;
            if (unsupported) {
                // A custom submission can extend beyond the entity's bounding box.
                overflow = true;
                break;
            }
            if (boundsOnly ? !lower.isFinite() || !upper.isFinite() : count == 0) continue;
            int row = ++actorCount * INTS_PER_ROW;
            store(rows, row, Math.nextDown(lower.x), Math.nextDown(lower.y), Math.nextDown(lower.z), 0);
            store(rows, row + 4, Math.nextUp(upper.x), Math.nextUp(upper.y), Math.nextUp(upper.z), 0);
            rows[row + 8] = boundsOnly ? 1 : 0;
            if (boundsOnly) triangleCount = first;
            else buildActorTree(first, triangleCount, row);
        }
        rows[0] = actorCount;
        rows[1] = overflow ? 1 : 0;

        // Triangle texels 1, 3 and 5 reserve their final word for tree data.
        for (int word = 0; word < nodeCount * NODE_WORDS; word++) {
            int triangle = TRIANGLE_START + word / 3;
            rows[triangle * INTS_PER_ROW + 7 + (word % 3) * 8] = tree[word];
        }
    }

    private void buildActorTree(int first, int end, int actorRow) {
        if (end - first <= LEAF_TRIANGLES) {
            rows[actorRow + 9] = first;
            rows[actorRow + 10] = first - end;
            return;
        }

        for (int triangle = first; triangle < end; triangle++) {
            triangleOrder[triangle] = triangle;
        }
        int middle = splitTriangles(first, end, upper.x - lower.x, upper.y - lower.y, upper.z - lower.z);
        rows[actorRow + 9] = buildActorNode(first, middle);
        rows[actorRow + 10] = buildActorNode(middle, end);

        for (int triangle = first; triangle < end; triangle++) {
            System.arraycopy(rows, (TRIANGLE_START + triangleOrder[triangle]) * INTS_PER_ROW,
                triangleReorder, (triangle - first) * INTS_PER_ROW, INTS_PER_ROW);
        }
        System.arraycopy(triangleReorder, 0, rows, (TRIANGLE_START + first) * INTS_PER_ROW,
            (end - first) * INTS_PER_ROW);
    }

    private int buildActorNode(int first, int end) {
        int node = nodeCount++;
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (int i = first; i < end; i++) {
            int bounds = triangleOrder[i] * 6;
            minX = Math.min(minX, triangleBounds[bounds]);
            minY = Math.min(minY, triangleBounds[bounds + 1]);
            minZ = Math.min(minZ, triangleBounds[bounds + 2]);
            maxX = Math.max(maxX, triangleBounds[bounds + 3]);
            maxY = Math.max(maxY, triangleBounds[bounds + 4]);
            maxZ = Math.max(maxZ, triangleBounds[bounds + 5]);
        }

        // A negative second word encodes a leaf's triangle count.
        int left = first, right = first - end;
        if (end - first > LEAF_TRIANGLES) {
            int middle = splitTriangles(first, end, maxX - minX, maxY - minY, maxZ - minZ);
            left = buildActorNode(first, middle);
            right = buildActorNode(middle, end);
        }
        int offset = node * NODE_WORDS;
        store(tree, offset, Math.nextDown(minX), Math.nextDown(minY), Math.nextDown(minZ), left);
        store(tree, offset + 4, Math.nextUp(maxX), Math.nextUp(maxY), Math.nextUp(maxZ), right);
        return node;
    }

    private int splitTriangles(int first, int end, float extentX, float extentY, float extentZ) {
        int axis = extentX >= Math.max(extentY, extentZ) ? 0 : extentY >= extentZ ? 1 : 2;
        IntArrays.quickSort(triangleOrder, first, end, (a, b) ->
            Float.compare(triangleBounds[a * 6 + axis] + triangleBounds[a * 6 + axis + 3],
                triangleBounds[b * 6 + axis] + triangleBounds[b * 6 + axis + 3]));
        return (first + end) / 2;
    }

    private static boolean visibleToViewer(Minecraft client, Entity entity) {
        if (client.player == null) return false;
        if (entity instanceof Player player && ClientAudienceState.isObserving(player.getUUID())) {
            return ClientAudienceState.inObservedMatch() && ClientAudienceState.isOrdinaryObserver(player.getUUID());
        }
        return !entity.isSpectator() && !entity.isInvisibleTo(client.player);
    }

    void upload() {
        GL45C.glTextureSubImage2D(mesh, 0, 0, 0, WIDTH, TRIANGLE_START + triangleCount,
            GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT, rows);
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
        if (!vertices.begin(submit.renderType(), null)) return;
        modelPose.last().set(submit.pose());
        var model = submit.model();
        model.setupAnim(submit.state());
        VertexConsumer consumer = submit.uvMapping() == null ? vertices : submit.uvMapping().wrap(vertices);
        model.renderToBuffer(modelPose, consumer, submit.lightCoords(), submit.overlayCoords(), submit.tintedColor());
        vertices.end();
    }

    private void captureItem(ItemFeatureRenderer.Submit submit) {
        quadInstance.setLightCoords(submit.lightCoords());
        quadInstance.setOverlayCoords(submit.overlayCoords());
        for (var quad : submit.quads()) {
            captureQuad(quad, quad.materialInfo().itemRenderType(), submit.pose(), submit.tintLayers(), -1);
        }
    }

    private void captureBlock(BlockModelFeatureRenderer.Submit submit) {
        quadInstance.setLightCoords(submit.lightCoords());
        quadInstance.setOverlayCoords(submit.overlayCoords());
        for (var part : submit.modelParts()) {
            for (var direction : Direction.values()) {
                for (var quad : part.getQuads(direction)) {
                    captureQuad(quad, submit.renderType(), submit.pose(), submit.tintLayers(), submit.tintColor());
                }
            }
            for (var quad : part.getQuads(null)) {
                captureQuad(quad, submit.renderType(), submit.pose(), submit.tintLayers(), submit.tintColor());
            }
        }
    }

    private void captureQuad(BakedQuad quad, RenderType type, PoseStack.Pose pose, int[] tints, int baseColor) {
        if (!vertices.begin(type, quad.materialInfo().sprite())) return;
        vertices.flags |= (quad.materialInfo().lightEmission() & 15) << 4;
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
        int x = sprite == null ? 0 : sprite.getX(), y = sprite == null ? 0 : sprite.getY();
        int regionWidth = sprite == null ? width : sprite.contents().width();
        int regionHeight = sprite == null ? height : sprite.contents().height();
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
                    atlasX | atlasY << 16, (atlasX + regionWidth - 1) | (atlasY + regionHeight - 1) << 16);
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

    private static void store(int[] data, int offset, float x, float y, float z, int w) {
        data[offset] = Float.floatToRawIntBits(x);
        data[offset + 1] = Float.floatToRawIntBits(y);
        data[offset + 2] = Float.floatToRawIntBits(z);
        data[offset + 3] = w;
    }

    private record TextureRegion(GpuTexture texture, TextureAtlasSprite sprite, int level, int x, int y, int width, int height) {}
    private record AtlasPosition(int width, int height, int offsetX, int offsetY, int min, int max) {}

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
            flags = (type.pipeline().isCull() ? 1 : 0) | (type.hasBlending() ? 2 : 0) | (texture == null ? 4 : 0);
            var targets = type.pipeline().getColorTargetStates();
            var target = targets.isEmpty() ? null : targets.getFirst();
            if (target != null) {
                var blend = target.blendFunction().orElse(null);
                if (blend != null && !blend.color().equals(BlendFunction.TRANSLUCENT.color())
                        && !blend.color().equals(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA.color())) flags |= 8;
            }
            alphaThreshold = Float.parseFloat(type.pipeline().getShaderDefines().values().getOrDefault("ALPHA_CUTOUT", "0"));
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
            if (triangleCount == TRIANGLES) {
                boundsOnly = true;
                return;
            }
            int bounds = triangleCount * 6;
            triangleBounds[bounds] = Math.min(x[a], Math.min(x[b], x[c]));
            triangleBounds[bounds + 1] = Math.min(y[a], Math.min(y[b], y[c]));
            triangleBounds[bounds + 2] = Math.min(z[a], Math.min(z[b], z[c]));
            triangleBounds[bounds + 3] = Math.max(x[a], Math.max(x[b], x[c]));
            triangleBounds[bounds + 4] = Math.max(y[a], Math.max(y[b], y[c]));
            triangleBounds[bounds + 5] = Math.max(z[a], Math.max(z[b], z[c]));

            int offset = (TRIANGLE_START + triangleCount++) * INTS_PER_ROW;
            vertex(offset, a);
            vertex(offset + 8, b);
            vertex(offset + 16, c);
            rows[offset + 24] = flags;
            rows[offset + 25] = Float.floatToRawIntBits(alphaThreshold);
            rows[offset + 26] = texture == null ? 0 : texture.min;
            rows[offset + 27] = texture == null ? 0 : texture.max;
        }

        private void vertex(int offset, int vertex) {
            float s = texture == null ? 0 : u[vertex] * texture.width + texture.offsetX;
            float t = texture == null ? 0 : v[vertex] * texture.height + texture.offsetY;
            store(rows, offset, x[vertex], y[vertex], z[vertex], Float.floatToRawIntBits(s));
            rows[offset + 4] = Float.floatToRawIntBits(t);
            rows[offset + 5] = color[vertex];
            rows[offset + 6] = light[vertex];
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
