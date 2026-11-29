package net.methanium.veiled.client.navigation;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.presentation.GuidancePipelines;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;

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

    static final GuidancePipelines PIPELINES = GuidancePipelines.create("navigation_surface", SNIPPET);

    private NavigationSurfaceMaterial() {}
}
