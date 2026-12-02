package net.methanium.veiled.mixin.client.panorama;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GameRenderer.class)
public interface PanoramaRendererAccess {
    @Mutable @Accessor("mainRenderTarget") void veiled$target(RenderTarget target);
    @Accessor("renderBlockOutline") boolean veiled$outline();
}
