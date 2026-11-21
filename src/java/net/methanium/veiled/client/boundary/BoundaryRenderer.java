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
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.MipmappedTexture;
import net.minecraft.util.ARGB;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

// Submission adapter: the level renderer calls it in its classic translucent pass and in every OIT stage.
public final class BoundaryRenderer {
    private static final RenderStateDataKey<BoundaryRenderFrame> FRAME = RenderStateDataKey.create(() -> "veiled boundary frame");
    private static final int INFO_SIZE = new Std140SizeCalculator().putVec4().putVec4().putVec4().putVec4().putVec4().get();
    private static MappableRingBuffer info;
    private static GpuBuffer vertices;
    private static BoundaryMeshCache.Mesh uploaded;
    private static BoundaryRenderFrame prepared;
    private static boolean textureLoaded;

    private BoundaryRenderer() {}

    public static void register() {
        BoundaryMaterial.register();
        LevelExtractionEvents.END_EXTRACTION.register(context -> {
            var state = (FabricRenderState) context.levelState();
            var purpose = CapturePurpose.extract();
            state.setData(CapturePurpose.KEY, purpose);
            state.setData(FRAME, BoundaryRenderExtractor.extract(context, purpose));
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> close());
    }

    public static BoundaryRenderFrame frame(LevelRenderState state) {
        return ((FabricRenderState) state).getData(FRAME);
    }

    // Runs before the frame's render passes open: uploads a changed mesh, writes the frame's uniforms and reserves indices.
    public static void prepare(LevelRenderState state) {
        var frame = frame(state);
        prepared = frame != null && frame.drawBoundary() ? frame : null;
        if (prepared == null) return;
        if (!textureLoaded) {
            // Registered textures reload with resources; mipmaps keep the distant pattern stable.
            Minecraft.getInstance().getTextureManager().registerAndLoad(BoundaryMaterial.TEXTURE, new MipmappedTexture(BoundaryMaterial.TEXTURE, 4));
            textureLoaded = true;
        }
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
                    .setUv(data[i + 3], data[i + 4]).setColor(data[i + 6], 1f, 1f, data[i + 5] / BoundaryMaterial.FAR_DISTANCE_SCALE);
                try (var built = builder.buildOrThrow()) {
                    vertices = RenderSystem.getDevice().createBuffer(() -> "Veiled boundary vertices", GpuBuffer.USAGE_VERTEX, built.vertexBuffer());
                }
            }
            uploaded = mesh;
        }
        if (info == null) info = new MappableRingBuffer(() -> "Veiled boundary info", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, INFO_SIZE);
        info.rotate();
        var presentation = prepared.presentation();
        try (var view = info.currentBuffer().map(false, true)) {
            int tint = presentation.tintRgb();
            // The main target's viewport starts at its origin; the symmetric mask is independent of the fragment Y convention.
            Std140Builder.intoBuffer(view.data())
                .putVec4(ARGB.red(tint) / 255f, ARGB.green(tint) / 255f, ARGB.blue(tint) / 255f, (float) presentation.opacity())
                .putVec4(0, 0, prepared.viewportWidth(), prepared.viewportHeight())
                .putVec4(prepared.bodyMinX(), prepared.bodyMinY(), prepared.bodyMinZ(), BoundaryMaterial.NEAR_DISTANCE)
                .putVec4(prepared.bodyMaxX(), prepared.bodyMaxY(), prepared.bodyMaxZ(), BoundaryMaterial.FAR_DISTANCE_SCALE)
                // A third-person camera frames the body at the center, so the clear center would hide the nearby wall
                .putVec4(prepared.firstPerson() ? (float) presentation.innerRadius() : -1, prepared.firstPerson() ? (float) presentation.outerRadius() : 0,
                    1, (float) presentation.contrast());
        }
        RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).requestIndexCount(6 * mesh.quads());
    }

    public static void render(RenderPass pass) {
        if (prepared != null) draw(pass, BoundaryMaterial.CLASSIC);
    }

    // Every stage draws the same frame, so the mask reaches transmittance and depth bounds as well as color.
    public static void renderOit(OitStage stage, RenderPass pass) {
        if (prepared != null) draw(pass, BoundaryMaterial.OIT.getPipeline(stage));
    }

    private static void draw(RenderPass pass, RenderPipeline pipeline) {
        var texture = Minecraft.getInstance().getTextureManager().getTexture(BoundaryMaterial.TEXTURE);
        var frame = prepared;
        var presentation = frame.presentation();
        float scroll = presentation.reducedMotion() ? 0 : (float) (frame.animationSeconds() * presentation.textureMotion() % 1);
        var transforms = RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrixCopy(), new Vector4f(1, 1, 1, 1),
            new Vector3f(frame.offsetX(), frame.offsetY(), frame.offsetZ()), new Matrix4f().translation(scroll, 0, 0));
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        pass.pushDebugGroup(() -> "Veiled movement boundary");
        RenderSystem.bindDefaultUniforms(pass);
        pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
        pass.setUniform("DynamicTransforms", transforms);
        pass.setUniform("BoundaryInfo", info.currentBuffer());
        pass.setUniform("Sampler0", texture.getTextureView(), texture.getSampler());
        pass.setVertexBuffer(0, vertices.slice());
        pass.setIndexBuffer(indices.getBuffer(), indices.type());
        pass.drawIndexed(6 * frame.mesh().quads(), 1, 0, 0, 0);
        pass.popDebugGroup();
    }

    private static void close() {
        if (vertices != null) vertices.close();
        if (info != null) info.close();
        vertices = null;
        info = null;
        uploaded = null;
        prepared = null;
    }
}
