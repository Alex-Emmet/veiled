package net.methanium.veiled.client.boundary;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.position.boundary.BoundaryReason;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import net.minecraft.resources.Identifier;

// Texture, pipelines and proximity fade of the movement boundary. Collision never reads any of it.
final class BoundaryMaterial {
    static final Identifier TEXTURE = Veiled.id("textures/misc/movement_boundary.png");
    // Blocks between the body and a wall fragment where it starts fading out, and where outer and local walls vanish.
    static final float NEAR_DISTANCE = 0.75f, OUTER_FAR_DISTANCE = 4.5f, LOCAL_FAR_DISTANCE = 2.5f;
    // Vertex color alpha carries each wall's far distance as a fraction of this scale.
    static final float FAR_DISTANCE_SCALE = 8.0f;
    private static final Identifier SHADER = Veiled.id("core/movement_boundary");
    private static final BindGroupLayout BOUNDARY_INFO = BindGroupLayout.builder()
        .withUniform("BoundaryInfo", UniformType.UNIFORM_BUFFER).build();
    private static final RenderPipeline.Snippet SNIPPET = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
        .withVertexShader(SHADER)
        .withFragmentShader(SHADER)
        .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
        .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
        .withBindGroupLayout(BOUNDARY_INFO)
        .withCull(false)
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.QUADS)
        .buildSnippet();
    // Straight alpha out of the shader, multiplied by source alpha while compositing; scene depth test without writes.
    static final RenderPipeline CLASSIC = RenderPipeline.builder(SNIPPET)
        .withLocation(Veiled.id("pipeline/movement_boundary"))
        .withBindGroupLayout(BindGroupLayouts.PROJECTION)
        .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
        .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .build();
    // The OIT snippets add each stage's defines, targets, blending and scene depth test.
    static final OitPipelineSet OIT = OitPipelineSet.builder("movement_boundary", RenderPipeline.builder(SNIPPET))
        .withDepthBoundsModifier(builder -> builder.withLocation(Veiled.id("pipeline/oit_depth_bounds_movement_boundary")))
        .withTransmittanceModifier(builder -> builder.withLocation(Veiled.id("pipeline/oit_transmittance_movement_boundary")))
        .withAccumulateModifier(builder -> builder.withLocation(Veiled.id("pipeline/oit_accumulate_movement_boundary")))
        .build();

    private BoundaryMaterial() {}

    // Match and meeting walls show from farther away than the seat and execution walls the player stands beside.
    static float farDistance(BoundaryReason reason) {
        return switch (reason) {
            case MAP, MEETING -> OUTER_FAR_DISTANCE;
            case SEAT, EXECUTION -> LOCAL_FAR_DISTANCE;
        };
    }

    // A player held at a seat sees its wall only around the feet, so it never blocks the view of the table.
    static float heightFade(BoundaryReason reason) {
        return reason == BoundaryReason.SEAT ? 1 : 0;
    }

    // Before the first resource load, so shader reloads compile the pipelines with vanilla's.
    static void register() {
        RenderPipelines.register(CLASSIC);
        RenderPipelines.register(OIT);
    }
}
