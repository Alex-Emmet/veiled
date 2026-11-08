package net.methanium.veiled.mixin.client.panorama;

import net.minecraft.client.renderer.state.gui.*;
import net.methanium.veiled.client.panorama.PanoramaBackgroundRenderer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiRenderState.class)
public abstract class PanoramaGuiStateMixin {
    @Shadow public PanoramaRenderState panoramaRenderState;
    @Inject(method="reset",at=@At("HEAD"))
    private void veiled$retireDiscardedFrame(CallbackInfo ci){PanoramaBackgroundRenderer.discard(panoramaRenderState);}
}
