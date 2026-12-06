package net.methanium.veiled.client.atmosphere.scene;

import static net.methanium.veiled.client.atmosphere.scene.SceneActorGeometry.store;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import net.methanium.veiled.client.atmosphere.scene.ActorAtlas.Position;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.ARGB;
import org.joml.Vector3f;

final class SceneActorVertices implements VertexConsumer {
    private final ActorAtlas atlas;
    private final SceneActorGeometry dynamic;
    private final Vector3f actorOffset, lower, upper;
    private boolean boundsOnly, unsupported;
    private final float[] x = new float[4], y = new float[4], z = new float[4];
    private final float[] u = new float[4], v = new float[4];
    private final int[] color = new int[4], light = new int[4];
    private final Vector3f position = new Vector3f();
    private int index, size, flags;
    private float alphaThreshold;
    private Position texture;

    SceneActorVertices(ActorAtlas atlas, SceneActorGeometry dynamic, Vector3f actorOffset, Vector3f lower, Vector3f upper) {
        this.atlas = atlas;
        this.dynamic = dynamic;
        this.actorOffset = actorOffset;
        this.lower = lower;
        this.upper = upper;
    }

    void beginActor() {
        unsupported = false;
    }

    boolean unsupported() {
        return unsupported;
    }

    boolean begin(RenderType type, TextureAtlasSprite sprite, boolean boundsOnly) {
        this.boundsOnly = boundsOnly;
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

    void material(int itemMaterial, int emission) {
        flags |= ActorSurface.material(texture, itemMaterial, emission);
    }

    boolean end() {
        if (index + 1 == size) flush();
        else if (index >= 0) unsupported = true;
        index = -1;
        return boundsOnly;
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
        int offset = dynamic.append(x[a] + actorOffset.x, y[a] + actorOffset.y, z[a] + actorOffset.z,
            x[b] + actorOffset.x, y[b] + actorOffset.y, z[b] + actorOffset.z,
            x[c] + actorOffset.x, y[c] + actorOffset.y, z[c] + actorOffset.z);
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
        store(dynamic.rows, offset, x[vertex] + actorOffset.x, y[vertex] + actorOffset.y,
            z[vertex] + actorOffset.z, Float.floatToRawIntBits(s));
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
