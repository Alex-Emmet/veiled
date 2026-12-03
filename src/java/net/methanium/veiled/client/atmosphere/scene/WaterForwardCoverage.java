package net.methanium.veiled.client.atmosphere.scene;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.Set;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector2f;
import org.joml.Vector4f;
import org.joml.Vector4i;

final class WaterForwardCoverage {
    private final Matrix4f projection;
    private final Matrix4f modelView;
    private final Matrix4f viewProjection;
    private final Vector4i descriptor;
    private final Vector2f revision;
    private final Set<FeatureRenderPhase<?>> forwardPhases;
    private final ArrayList<Draw> draws = new ArrayList<>(RendererContract.WATER_TEXT_RECTS);
    private final Vector4f clip = new Vector4f();
    private boolean supported = true;
    private boolean hasVertices;
    private boolean expectsText;

    WaterForwardCoverage(Matrix4fc projection, Matrix4fc modelView, Vector4i descriptor, Vector2f revision,
            Set<FeatureRenderPhase<?>> forwardPhases) {
        this.projection = new Matrix4f(projection);
        this.modelView = new Matrix4f(modelView);
        viewProjection = new Matrix4f(projection).mul(modelView);
        this.descriptor = descriptor;
        this.revision = revision;
        this.forwardPhases = forwardPhases;
        supported = viewProjection.isFinite() && descriptor.y > 0 && descriptor.z > 0;
    }

    boolean complete() { return supported && hasVertices; }
    boolean clear() { return supported && !expectsText && !hasVertices; }
    int count() { return draws.size(); }
    Vector4f bounds(int index) { return index < draws.size() ? draws.get(index).bounds() : new Vector4f(); }
    Vector4i descriptor() { return descriptor; }
    Vector2f revision() { return revision; }
    Matrix4f projection() { return projection; }
    Matrix4f modelView() { return modelView; }
    boolean watches(FeatureRenderPhase<?> phase) { return forwardPhases.contains(phase); }

    void expectText() { expectsText = true; }

    void reject() {
        supported = false;
    }

    VertexConsumer capture(Matrix4fc pose, VertexConsumer target) {
        if (!supported) return target;
        for (var draw : draws) {
            if (draw.pose().equals(pose, 0.0f)) return new Capture(target, draw.bounds());
        }
        if (draws.size() >= RendererContract.WATER_TEXT_RECTS) {
            reject();
            return target;
        }
        var bounds = new Vector4f(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
        draws.add(new Draw(new Matrix4f(pose), bounds));
        return new Capture(target, bounds);
    }

    private record Draw(Matrix4f pose, Vector4f bounds) {}

    private final class Capture implements VertexConsumer {
        private final VertexConsumer target;
        private final Vector4f bounds;

        private Capture(VertexConsumer target, Vector4f bounds) {
            this.target = target;
            this.bounds = bounds;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            viewProjection.transform(clip.set(x, y, z, 1.0f));
            if (!clip.isFinite() || clip.w <= 1e-4f || Math.abs(clip.z) > clip.w) {
                reject();
            } else {
                float u = 0.5f + 0.5f * (clip.x / clip.w);
                float v = 0.5f + 0.5f * (clip.y / clip.w);
                bounds.set(Math.min(bounds.x, u), Math.min(bounds.y, v),
                    Math.max(bounds.z, u), Math.max(bounds.w, v));
                hasVertices = true;
            }
            target.addVertex(x, y, z);
            return this;
        }

        @Override public VertexConsumer setColor(int r, int g, int b, int a) { target.setColor(r, g, b, a); return this; }
        @Override public VertexConsumer setColor(int color) { target.setColor(color); return this; }
        @Override public VertexConsumer setUv(float u, float v) { target.setUv(u, v); return this; }
        @Override public VertexConsumer setUv1(int u, int v) { target.setUv1(u, v); return this; }
        @Override public VertexConsumer setUv2(int u, int v) { target.setUv2(u, v); return this; }
        @Override public VertexConsumer setUv3(float u, float v) { target.setUv3(u, v); return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { target.setNormal(x, y, z); return this; }
        @Override public VertexConsumer setLineWidth(float width) { target.setLineWidth(width); return this; }
    }
}
