package net.methanium.veiled.mixin.client.panorama;

import net.methanium.veiled.client.panorama.PanoramaBackgroundRenderer;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.CubeMap;
import net.minecraft.client.renderer.state.gui.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiRenderer.class)
public abstract class PanoramaGuiMixin {
    @Shadow @Final private GuiRenderState renderState;
    @Unique private PanoramaRenderState veiled$drawn;
    @Inject(method="render",at=@At("HEAD"))
    private void veiled$retainFrame(CallbackInfo ci){veiled$drawn=renderState.panoramaRenderState;}
    @Redirect(method="render",at=@At(value="INVOKE",target="Lnet/minecraft/client/renderer/CubeMap;render(FF)V"))
    private void veiled$drawPanorama(CubeMap cube,float pitch,float yaw){PanoramaBackgroundRenderer.draw(cube,pitch,yaw,veiled$drawn);}
    @Inject(method="render",at=@At("TAIL"))
    private void veiled$retireFrame(CallbackInfo ci){PanoramaBackgroundRenderer.discard(veiled$drawn);veiled$drawn=null;}
}
