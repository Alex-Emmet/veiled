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
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Small glowing particles that fly around the guidance line towards the destination. */
final class GuidanceTrail {
    static final GuidancePipelines PIPELINES = GuidancePipelines.create("guidance_trail",
        RenderPipeline.builder(GuidancePipelines.COLORED_QUADS)
            .withVertexShader(Veiled.id("core/guidance_trail"))
            .withFragmentShader(Veiled.id("core/guidance_trail"))
            .buildSnippet());

    private static final int LIMIT = 64;
    private static final double RANGE = 16, FULL_RANGE = 10;
    private static final double SHORTEST_LIFE = 1.6, LONGEST_LIFE = 3.2;
    private static final double SPEED = .9;
    private static final double SPREAD = .5;
    private static final double SWAY = .12, SWAY_RATE = 2.5;
    private static final double SMALLEST = .04, LARGEST = .09;

    record Particle(Vec3 position, double size, double alpha) {}

    /** Flies beside a point that moves along the line. */
    private static final class Mote {
        final Vec3 side, velocity, sway;
        final double speed, phase, size, born, life;
        double along;
        // The point on the drawn line, and how far it was from the current line when that replaced another.
        Vec3 point, lag;

        Mote(Vec3 side, Vec3 velocity, Vec3 sway, double speed, double phase, double size, double born, double life) {
            this.side = side;
            this.velocity = velocity;
            this.sway = sway;
            this.speed = speed;
            this.phase = phase;
            this.size = size;
            this.born = born;
            this.life = life;
        }

        void attach(Vec3 drawn, GuidanceTransition line) {
            point = drawn;
            along = line.along(drawn);
            double remaining = line.remaining();
            lag = remaining == 0 ? Vec3.ZERO : drawn.subtract(line.at(along)).scale(1 / remaining);
        }

        Vec3 position(double time) {
            double age = time - born;
            return point.add(side).add(velocity.scale(age)).add(sway.scale(Math.sin(phase + SWAY_RATE * age)));
        }
    }

    private final RandomSource random = RandomSource.create();
    private final List<Mote> motes = new ArrayList<>();
    private boolean still;
    private double time, due;
    private MappableRingBuffer vertices;
    private GpuBufferSlice transform;
    private int count;

    /** Moves the particles with the line and adds new ones beside the drawn legs. */
    List<Particle> update(double seconds, GuidanceTransition line, List<NavigationSurfaceRenderer.Leg> legs, Vec3 feet, double hidden, double visibility,
            boolean still, ParticleStatus setting) {
        if (this.still != still || legs.isEmpty()) reset();
        this.still = still;
        time += seconds;
        motes.removeIf(mote -> time - mote.born >= mote.life);
        int limit = switch (setting) {
            case ALL -> LIMIT;
            case DECREASED -> LIMIT / 2;
            case MINIMAL -> 0;
        };
        if (motes.size() > limit) motes.subList(limit, motes.size()).clear();
        for (var mote : motes) {
            if (line.replaced()) mote.attach(mote.point, line);
            mote.along += mote.speed * seconds;
            mote.point = line.at(mote.along).add(mote.lag.scale(line.remaining()));
        }
        double range = Math.min(visibility, RANGE);
        due = Math.min(limit, due + seconds * limit / LONGEST_LIFE);
        for (; due >= 1; due--) if (motes.size() < limit) spawn(line, legs, range, still);

        var particles = new ArrayList<Particle>();
        for (var mote : motes) {
            var position = mote.position(time);
            double distance = GuidanceAnchor.bodyDistance(position, feet);
            double alpha = Math.sin(Math.PI * (time - mote.born) / mote.life)
                * GuidanceAppearance.smoothstep(hidden, hidden * GuidanceAnchor.FADE, distance - mote.size)
                * (1 - GuidanceAppearance.smoothstep(Math.min(FULL_RANGE, .75 * range), range, distance));
            if (alpha > .01) particles.add(new Particle(position, mote.size, alpha));
        }
        return particles;
    }

    private void spawn(GuidanceTransition line, List<NavigationSurfaceRenderer.Leg> legs, double range, boolean still) {
        double place = random.nextDouble() * range;
        for (var leg : legs) {
            double length = leg.delta().length(), at = place - leg.travelled();
            if (at < Math.max(0, leg.visibleFrom()) || at >= length) continue;
            var direction = leg.delta().scale(1 / length);
            var side = direction.cross(scatter()).scale(SPREAD);
            var mote = new Mote(side, still ? Vec3.ZERO : scatter().scale(.15), still ? Vec3.ZERO : scatter().scale(SWAY),
                still ? 0 : SPEED * (.5 + random.nextDouble()), 2 * Math.PI * random.nextDouble(), Mth.lerp(random.nextDouble(), SMALLEST, LARGEST), time,
                Mth.lerp(random.nextDouble(), SHORTEST_LIFE, LONGEST_LIFE));
            mote.attach(leg.from().add(direction.scale(at)), line);
            motes.add(mote);
            return;
        }
    }

    private Vec3 scatter() { return new Vec3(random.nextDouble() * 2 - 1, random.nextDouble() * 2 - 1, random.nextDouble() * 2 - 1); }

    void reset() {
        motes.clear();
        due = 0;
    }

    void prepare(List<Particle> particles, Vec3 camera, int tint, double opacity, Matrix4f modelView) {
        count = 0;
        if (particles.isEmpty() || opacity <= .01) return;
        int stride = DefaultVertexFormat.POSITION_TEX_COLOR.getVertexSize();
        if (vertices == null) vertices = new MappableRingBuffer(() -> "Veiled guidance trail vertices",
            GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_MAP_WRITE, LIMIT * 4 * stride);
        vertices.rotate();
        // A deeper shade than the line, so small particles do not look white.
        int color = ARGB.multiply(tint, tint);
        try (var view = vertices.currentBuffer().map(false, true)) {
            for (var particle : particles) write(view.data(), particle, camera, color, opacity);
        }
        count = particles.size();
        transform = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(1, 1, 1, 1), new Vector3f(), new Matrix4f());
        RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).requestIndexCount(6 * count);
    }

    private static void write(ByteBuffer bytes, Particle particle, Vec3 camera, int color, double opacity) {
        var center = particle.position().subtract(camera);
        var right = center.cross(Math.abs(center.y) < .99 * center.length() ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0)).normalize();
        var up = right.cross(center).normalize();
        for (int corner : new int[] {0, 1, 3, 2}) {
            int x = 2 * (corner & 1) - 1, y = 2 * (corner >> 1) - 1;
            var point = center.add(right.scale(x * particle.size())).add(up.scale(y * particle.size()));
            bytes.putFloat((float) point.x).putFloat((float) point.y).putFloat((float) point.z).putFloat(x).putFloat(y)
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
