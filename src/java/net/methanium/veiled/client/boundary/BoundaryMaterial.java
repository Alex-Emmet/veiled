package net.methanium.veiled.client.boundary;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.presentation.GuidancePipelines;
import net.methanium.veiled.position.boundary.BoundaryReason;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

// Texture, pipelines and proximity fade of the movement boundary. Collision never reads any of it.
final class BoundaryMaterial {
    // Blocks between the body and a wall fragment where it starts fading out, and where outer and local walls vanish.
    static final float NEAR_DISTANCE = 0.75f, OUTER_FAR_DISTANCE = 5.5f, LOCAL_FAR_DISTANCE = 3.5f;
    // Vertex color alpha carries each wall's far distance as a fraction of this scale.
    static final float FAR_DISTANCE_SCALE = 8.0f;
    // The destination ring shows early enough to replace the guidance line before the line's hidden area reaches it.
    static final float DESTINATION_FAR_DISTANCE = FAR_DISTANCE_SCALE;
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
    static final GuidancePipelines PIPELINES = GuidancePipelines.create("movement_boundary", SNIPPET);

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
}
