package net.methanium.veiled.client.navigation;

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
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.oit.OitPipelineSet;

final class NavigationSurfaceMaterial {
    private static final BindGroupLayout INFO = BindGroupLayout.builder()
        .withUniform("NavigationInfo", UniformType.UNIFORM_BUFFER).build();
    private static final RenderPipeline.Snippet SNIPPET = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
        .withVertexShader(Veiled.id("core/navigation_surface"))
        .withFragmentShader(Veiled.id("core/navigation_surface"))
        .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
        .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
        .withBindGroupLayout(INFO)
        .withCull(false)
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .buildSnippet();

    static final RenderPipeline CLASSIC = RenderPipeline.builder(SNIPPET)
        .withLocation(Veiled.id("pipeline/navigation_surface"))
        .withBindGroupLayout(BindGroupLayouts.PROJECTION)
        .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
        .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .build();

    static final OitPipelineSet OIT = OitPipelineSet.builder("navigation_surface", RenderPipeline.builder(SNIPPET))
        .withDepthBoundsModifier(builder -> builder.withLocation(Veiled.id("pipeline/oit_depth_bounds_navigation_surface")))
        .withTransmittanceModifier(builder -> builder.withLocation(Veiled.id("pipeline/oit_transmittance_navigation_surface")))
        .withAccumulateModifier(builder -> builder.withLocation(Veiled.id("pipeline/oit_accumulate_navigation_surface")))
        .build();

    private NavigationSurfaceMaterial() {}

    static void register() {
        RenderPipelines.register(CLASSIC);
        RenderPipelines.register(OIT);
    }
}
