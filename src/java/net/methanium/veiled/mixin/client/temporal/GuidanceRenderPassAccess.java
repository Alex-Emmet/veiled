package net.methanium.veiled.mixin.client.temporal;

import com.mojang.renderpearl.frontend.FrontendRenderPass;
import com.mojang.renderpearl.frontend.FrontendRenderPipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(FrontendRenderPass.class)
public interface GuidanceRenderPassAccess {
    @Accessor("boundPipeline")
    FrontendRenderPipeline veiled$boundPipeline();
}
