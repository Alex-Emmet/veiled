package net.methanium.veiled.client.presentation;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.atmosphere.temporal.GuidanceTemporalUniform;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.oit.OitPipelineSet;

public record GuidancePipelines(RenderPipeline classic, RenderPipeline temporal, RenderPipeline reactiveMask,
        OitPipelineSet oit) {
    /** Shared state of materials drawn as double-sided, textured and colored quads. */
    public static final RenderPipeline.Snippet COLORED_QUADS = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
        .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
        .withCull(false)
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.QUADS)
        .buildSnippet();

    public static GuidancePipelines create(String name, RenderPipeline.Snippet material) {
        var classic = RenderPipeline.builder(material)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .buildSnippet();
        var temporal = RenderPipeline.builder(classic)
            .withBindGroupLayout(GuidanceTemporalUniform.LAYOUT)
            .withShaderDefine("VEILED_GUIDANCE_TEMPORAL")
            .buildSnippet();

        return new GuidancePipelines(
            RenderPipeline.builder(classic).withLocation(Veiled.id("pipeline/" + name)).build(),
            RenderPipeline.builder(temporal).withLocation(Veiled.id("pipeline/" + name + "_temporal")).build(),
            RenderPipeline.builder(temporal).withLocation(Veiled.id("pipeline/" + name + "_reactive"))
                .withShaderDefine("VEILED_GUIDANCE_MASK")
                .withColorTargetState(new ColorTargetState(BlendFunction.MAX))
                .build(),
            OitPipelineSet.builder(name, RenderPipeline.builder(material))
                .withDepthBoundsModifier(builder -> builder.withLocation(Veiled.id("pipeline/oit_depth_bounds_" + name)))
                .withTransmittanceModifier(builder -> builder.withLocation(Veiled.id("pipeline/oit_transmittance_" + name)))
                .withAccumulateModifier(builder -> builder.withLocation(Veiled.id("pipeline/oit_accumulate_" + name)))
                .build()
        );
    }

    public void register() {
        RenderPipelines.register(classic);
        RenderPipelines.register(temporal);
        RenderPipelines.register(reactiveMask);
        RenderPipelines.register(oit);
    }
}
