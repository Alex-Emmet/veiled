package net.methanium.veiled.client.boundary;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.client.presentation.GuidanceAppearance;
import net.methanium.veiled.client.atmosphere.temporal.GuidanceTemporalUniform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.util.ARGB;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

// Submission adapter: the level renderer calls it in its classic translucent pass and in every OIT stage.
public final class BoundaryRenderer {
    private static final RenderStateDataKey<BoundaryRenderFrame> FRAME = RenderStateDataKey.create(() -> "veiled boundary frame");
    private static final RenderStateDataKey<BoundaryRenderFrame> DESTINATION = RenderStateDataKey.create(() -> "veiled destination boundary frame");
    private static final int INFO_SIZE = new Std140SizeCalculator().putVec4().putVec4().putVec4().putVec4().putVec4()
        .putVec4().putVec4().putVec4().putVec4().get();
    private static final BoundaryRenderer MOVEMENT = new BoundaryRenderer(false);
    private static final BoundaryRenderer GUIDANCE = new BoundaryRenderer(true);

    private final boolean guidance;
    private MappableRingBuffer info;
    private GpuBuffer vertices;
    private BoundaryMeshCache.Mesh uploaded;
    private BoundaryRenderFrame prepared;

    private BoundaryRenderer(boolean guidance) { this.guidance = guidance; }

    public static void register() {
        BoundaryMaterial.PIPELINES.register();
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            MOVEMENT.close();
            GUIDANCE.close();
            GuidanceTemporalUniform.close();
        });
    }

    public static void extract(LevelExtractionContext context, CapturePurpose purpose, double reach,
            List<BoundaryCrossings.Segment> line) {
        var state = (FabricRenderState) context.levelState();
        state.setData(FRAME, BoundaryRenderExtractor.extract(context, purpose, reach, line));
        state.setData(DESTINATION, BoundaryRenderExtractor.extractDestination(context, purpose, reach, line));
    }

    // The destination ring keeps its crossing while it takes over from the line.
    public static void fadeMovementCrossings(LevelRenderState state, double opacity) {
        var frame = frame(state);
        if (frame == null || frame.crossings().isEmpty() || opacity == 1) return;
        var crossings = opacity == 0 ? List.<BoundaryCrossings.Crossing>of() : frame.crossings().stream()
            .map(crossing -> new BoundaryCrossings.Crossing(crossing.point(), (float) (opacity * crossing.strength()))).toList();
        ((FabricRenderState) state).setData(FRAME, frame.withCrossings(crossings));
    }

    public static BoundaryRenderFrame frame(LevelRenderState state) {
        return ((FabricRenderState) state).getData(FRAME);
    }

    static BoundaryRenderFrame destination(LevelRenderState state) {
        return ((FabricRenderState) state).getData(DESTINATION);
    }

    public static boolean destinationPrepared() { return GUIDANCE.prepared != null; }

    // Runs before the frame's render passes open: uploads a changed mesh, writes the frame's uniforms and reserves indices.
    public static void prepare(LevelRenderState state) {
        MOVEMENT.prepare(frame(state));
        GUIDANCE.prepare(destination(state));
    }

    private void prepare(BoundaryRenderFrame frame) {
        prepared = frame != null && frame.drawBoundary() ? frame : null;
        if (prepared == null) return;
        GuidanceAppearance.prepareTexture();
        var mesh = prepared.mesh();
        if (mesh != uploaded) {
            if (vertices != null) vertices.close();
            vertices = null;
            uploaded = null;
            var format = DefaultVertexFormat.POSITION_TEX_COLOR;
            try (var bytes = ByteBufferBuilder.exactlySized(format.getVertexSize() * 4 * mesh.quads())) {
                var builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, format);
                var data = mesh.vertices();
                for (int i = 0; i < data.length; i += BoundaryMeshCache.FLOATS_PER_VERTEX) builder.addVertex(data[i], data[i + 1], data[i + 2])
                    .setUv(data[i + 3], data[i + 4]).setColor(((int) data[i + 6] | (prepared.fadeFromFeet() ? 1 : 0)) / 255f, data[i + 7], data[i + 8],
                        (guidance ? BoundaryMaterial.DESTINATION_FAR_DISTANCE : data[i + 5]) / BoundaryMaterial.FAR_DISTANCE_SCALE);
                try (var built = builder.buildOrThrow()) {
                    vertices = RenderSystem.getDevice().createBuffer(() -> "Veiled boundary vertices", GpuBuffer.USAGE_VERTEX, built.vertexBuffer());
                }
            }
            uploaded = mesh;
        }
        if (info == null) info = new MappableRingBuffer(() -> "Veiled boundary info", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, INFO_SIZE);
        info.rotate();
        var presentation = prepared.presentation();
        boolean clearCenter = prepared.firstPerson() && !guidance;
        try (var view = info.currentBuffer().map(false, true)) {
            int tint = presentation.tintRgb();
            // The main target's viewport starts at its origin; the symmetric mask is independent of the fragment Y convention.
            var builder = Std140Builder.intoBuffer(view.data())
                .putVec4(ARGB.red(tint) / 255f, ARGB.green(tint) / 255f, ARGB.blue(tint) / 255f, (float) presentation.opacity())
                .putVec4(0, 0, prepared.viewportWidth(), prepared.viewportHeight())
                .putVec4(prepared.bodyMinX(), prepared.bodyMinY(), prepared.bodyMinZ(), BoundaryMaterial.NEAR_DISTANCE)
                .putVec4(prepared.bodyMaxX(), prepared.bodyMaxY(), prepared.bodyMaxZ(), BoundaryMaterial.FAR_DISTANCE_SCALE)
                // The clear center would hide a destination the player looks at, or the wall by the body in third person
                .putVec4(clearCenter ? (float) presentation.innerRadius() : -1, clearCenter ? (float) presentation.outerRadius() : 0,
                    guidance ? 1 : 0, (float) presentation.contrast());
            for (int i = 0; i < BoundaryCrossings.LIMIT; i++) {
                if (i >= prepared.crossings().size()) builder.putVec4(0, 0, 0, 0);
                else {
                    var crossing = prepared.crossings().get(i);
                    var point = crossing.point();
                    builder.putVec4((float) (point.x - mesh.originX()), (float) (point.y - mesh.originY()), (float) (point.z - mesh.originZ()), crossing.strength());
                }
            }
        }
        RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).requestIndexCount(6 * mesh.quads());
    }

    public static void render(RenderPass pass) {
        MOVEMENT.draw(pass, BoundaryMaterial.PIPELINES.classic(), null);
        GUIDANCE.draw(pass, BoundaryMaterial.PIPELINES.classic(), null);
    }

    static void renderTemporal(RenderPass pass, GpuBuffer temporal, boolean mask) {
        var pipeline = mask ? BoundaryMaterial.PIPELINES.reactiveMask() : BoundaryMaterial.PIPELINES.temporal();
        MOVEMENT.draw(pass, pipeline, temporal);
        GUIDANCE.draw(pass, pipeline, temporal);
    }

    // Every stage draws the same frame, so the mask reaches transmittance and depth bounds as well as color.
    public static void renderOit(OitStage stage, RenderPass pass) {
        var pipeline = BoundaryMaterial.PIPELINES.oit().getPipeline(stage);
        MOVEMENT.draw(pass, pipeline, null);
        GUIDANCE.draw(pass, pipeline, null);
    }

    private void draw(RenderPass pass, RenderPipeline pipeline, GpuBuffer temporal) {
        if (prepared == null) return;
        var texture = Minecraft.getInstance().getTextureManager().getTexture(GuidanceAppearance.TEXTURE);
        var frame = prepared;
        var presentation = frame.presentation();
        float scroll = GuidanceAppearance.phase(presentation, frame.animationSeconds());
        var transforms = RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrixCopy(), new Vector4f(1, 1, 1, 1),
            new Vector3f(frame.offsetX(), frame.offsetY(), frame.offsetZ()), new Matrix4f().translation(scroll, 0, 0));
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        pass.pushDebugGroup(() -> "Veiled movement boundary");
        RenderSystem.bindDefaultUniforms(pass);
        pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
        pass.setUniform("DynamicTransforms", transforms);
        pass.setUniform("BoundaryInfo", info.currentBuffer());
        if (temporal != null) pass.setUniform("TemporalFrameInfo", temporal);
        pass.setUniform("Sampler0", texture.getTextureView(), texture.getSampler());
        pass.setVertexBuffer(0, vertices.slice());
        pass.setIndexBuffer(indices.getBuffer(), indices.type());
        pass.drawIndexed(6 * frame.mesh().quads(), 1, 0, 0, 0);
        pass.popDebugGroup();
    }

    private void close() {
        if (vertices != null) vertices.close();
        if (info != null) info.close();
        vertices = null;
        info = null;
        uploaded = null;
        prepared = null;
    }
}
