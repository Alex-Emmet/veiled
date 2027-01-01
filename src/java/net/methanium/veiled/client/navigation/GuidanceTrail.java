package net.methanium.veiled.client.navigation;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.presentation.GuidanceAppearance;
import net.methanium.veiled.client.presentation.GuidancePipelines;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Places and draws small arrowheads along the guidance line without keeping a particle simulation. */
final class GuidanceTrail {
    static final GuidancePipelines PIPELINES = GuidancePipelines.create("guidance_trail",
        RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
            .withVertexShader(Veiled.id("core/guidance_trail"))
            .withFragmentShader(Veiled.id("core/guidance_trail"))
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withCull(false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .buildSnippet());

    private static final int LIMIT = 8;
    private static final double SPACING = 1.75;
    private static final double RANGE = 12, FULL_RANGE = 8;
    private static final double SPEED = 1.4;
    private static final double LENGTH = .36, HALF_WIDTH = .15;
    // Seen almost end-on, a particle grows along the line by up to this much, so its shape stays readable.
    private static final double STRETCH = 3.5;

    record Particle(Vec3 tail, Vec3 tip, double alpha) {}

    private MappableRingBuffer vertices;
    private GpuBufferSlice transform;
    private int count;

    static double drift(long millis) { return (millis / 1000. * SPEED) % (2 * SPACING); }

    /** Places the particles on the legs, from the player onwards and outside the hidden radius. */
    static List<Particle> along(List<NavigationSurfaceRenderer.Leg> legs, Vec3 feet, Vec3 camera, double hidden, double visibility, double drift,
            ParticleStatus setting) {
        if (setting == ParticleStatus.MINIMAL) return List.of();
        int every = setting == ParticleStatus.DECREASED ? 2 : 1;
        var particles = new ArrayList<Particle>();
        for (int i = 0; i < legs.size() && particles.size() < LIMIT; i++) {
            var leg = legs.get(i);
            double length = leg.delta().length();
            var direction = leg.delta().scale(1 / length);
            double start = Math.max(0, leg.visibleFrom());
            double end = Math.min(length, Math.min(visibility, RANGE) - leg.travelled());
            for (long index = (long) Math.ceil((leg.along() + start - drift) / SPACING);; index++) {
                double place = index * SPACING + drift - leg.along();
                if (place >= end || particles.size() == LIMIT) break;
                if (index % every != 0) continue;
                double turned = direction.cross(leg.from().add(direction.scale(place)).subtract(camera).normalize()).length();
                double reach = LENGTH / 2 * Math.min(STRETCH, 1 / turned);
                // Cut off at the ends of the leg, so nothing sticks out past a corner.
                var tail = leg.from().add(direction.scale(Math.max(start, place - reach)));
                var tip = leg.from().add(direction.scale(Math.min(end, place + reach)));
                var middle = tail.lerp(tip, .5);
                // Bound the entire quad, not just its endpoints, against the body's hidden area.
                double extent = Math.hypot(HALF_WIDTH, tail.distanceTo(tip) / 2);
                double separation = GuidanceAnchor.bodyDistance(middle, feet);
                double distance = Math.max(separation, leg.travelled() + place);
                double alpha = GuidanceAppearance.smoothstep(hidden, hidden * GuidanceAnchor.FADE, separation - extent)
                    * (1 - GuidanceAppearance.smoothstep(.75 * visibility, visibility, distance + extent))
                    * (1 - GuidanceAppearance.smoothstep(FULL_RANGE, RANGE, distance + extent))
                    // Seen exactly end-on there is no direction to show.
                    * GuidanceAppearance.smoothstep(.02, .06, turned)
                    * (i == legs.size() - 1 ? GuidanceAppearance.smoothstep(0, LENGTH, length - place) : 1);
                if (alpha > .01) particles.add(new Particle(tail, tip, alpha));
            }
        }
        return particles;
    }

    void prepare(List<Particle> particles, Vec3 camera, int tint, double opacity, Matrix4f modelView) {
        count = 0;
        if (particles.isEmpty() || opacity <= .01) return;
        int stride = DefaultVertexFormat.POSITION_TEX_COLOR.getVertexSize();
        if (vertices == null) vertices = new MappableRingBuffer(() -> "Veiled guidance trail vertices",
            GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_MAP_WRITE, LIMIT * 4 * stride);
        vertices.rotate();
        int color = ARGB.srgbLerp(.65f, tint, 0xFFFFFF);
        try (var view = vertices.currentBuffer().map(false, true)) {
            for (var particle : particles) write(view.data(), particle, camera, color, opacity);
        }
        count = particles.size();
        transform = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(1, 1, 1, 1), new Vector3f(), new Matrix4f());
        RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).requestIndexCount(6 * count);
    }

    /** Lies along the line and turns around it to face the camera. */
    private static void write(ByteBuffer bytes, Particle particle, Vec3 camera, int color, double opacity) {
        var tail = particle.tail().subtract(camera);
        var tip = particle.tip().subtract(camera);
        var side = tip.subtract(tail).cross(tail).normalize().scale(HALF_WIDTH);
        for (int corner : new int[] {0, 1, 3, 2}) {
            int end = corner >> 1, edge = 2 * (corner & 1) - 1;
            var point = (end == 0 ? tail : tip).add(side.scale(edge));
            bytes.putFloat((float) point.x).putFloat((float) point.y).putFloat((float) point.z).putFloat(end).putFloat(edge)
                .put((byte) ARGB.red(color)).put((byte) ARGB.green(color)).put((byte) ARGB.blue(color))
                .put((byte) (255 * particle.alpha() * opacity));
        }
    }

    int count() { return count; }

    void clear() { count = 0; }

    void draw(RenderPass pass, RenderPipeline pipeline, GpuBuffer temporal) {
        if (count == 0) return;
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        RenderSystem.bindDefaultUniforms(pass);
        pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
        pass.setUniform("DynamicTransforms", transform);
        if (temporal != null) pass.setUniform("TemporalFrameInfo", temporal);
        pass.setVertexBuffer(0, vertices.currentBuffer().slice());
        pass.setIndexBuffer(indices.getBuffer(), indices.type());
        pass.drawIndexed(6 * count, 1, 0, 0, 0);
    }

    void close() {
        clear();
        if (vertices != null) vertices.close();
        vertices = null;
    }
}
