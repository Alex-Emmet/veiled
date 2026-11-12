package net.methanium.veiled.mixin.client.panorama;

import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiRenderer.class)
public abstract class GuiRendererCloseMixin {
    @Shadow @Final private GuiRenderState renderState;

    @Inject(method = "close", at = @At("HEAD"))
    private void veiled$discardFrame(CallbackInfo ci) { renderState.reset(); }
}
